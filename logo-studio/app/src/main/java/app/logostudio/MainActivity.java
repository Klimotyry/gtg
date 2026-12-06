package app.logostudio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;

public final class MainActivity extends Activity implements CanvasView.Listener {
    private static final int REQ_SAVE_FILE = 11;
    private static final int BG = 0xFF17181C, PANEL = 0xFF22242A, TEXT = 0xFFE8EAED, MUTED = 0xFF9AA0A6,
            ACCENT = 0xFF4C8DFF;
    private static final int MAX_HISTORY = 80;

    private static final int[] TOOLS = {CanvasView.T_SELECT, CanvasView.T_BRUSH, CanvasView.T_LINE,
            CanvasView.T_RECT, CanvasView.T_ELLIPSE, CanvasView.T_TRIANGLE, CanvasView.T_POLYGON,
            CanvasView.T_STAR, CanvasView.T_TEXT};
    private static final int[] TOOL_ICONS = {Icons.SELECT, Icons.BRUSH, Icons.LINE, Icons.RECT,
            Icons.ELLIPSE, Icons.TRIANGLE, Icons.POLYGON, Icons.STAR, Icons.TEXT};
    private static final String[] TOOL_NAMES = {"Выбор", "Кисть", "Линия", "Прямоуг.", "Круг",
            "Треуг.", "Многоуг.", "Звезда", "Текст"};

    interface OnValue {
        void set(int value);
    }

    private CanvasView canvas;
    private LinearLayout contextBar, toolBar;
    private ImageView undoButton, redoButton;
    private float density;

    private final ArrayList<String> history = new ArrayList<>();
    private int historyPos = -1;
    private byte[] pendingFile;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        density = getResources().getDisplayMetrics().density;
        Window window = getWindow();
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        if (Build.VERSION.SDK_INT < 35) {
            window.setStatusBarColor(BG);
            window.setNavigationBarColor(BG);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(i.left, i.top, i.right, i.bottom);
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });

        // Top bar.
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(PANEL);
        top.setPadding(dp(4), 0, dp(4), 0);
        top.addView(iconButton(Icons.MENU, "Меню", v -> showMenu()));
        TextView title = new TextView(this);
        title.setText("Лого Студия");
        title.setTextColor(TEXT);
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(8), 0, dp(8), 0);
        top.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        undoButton = iconButton(Icons.UNDO, "Отменить", v -> undo());
        redoButton = iconButton(Icons.REDO, "Вернуть", v -> redo());
        top.addView(undoButton);
        top.addView(redoButton);
        top.addView(iconButton(Icons.LAYERS, "Слои", v -> showLayers()));
        top.addView(iconButton(Icons.EXPORT, "Экспорт", v -> showExport()));
        root.addView(top, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52)));

        canvas = new CanvasView(this);
        canvas.listener = this;
        root.addView(canvas, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        contextBar = new LinearLayout(this);
        contextBar.setGravity(Gravity.CENTER_VERTICAL);
        contextBar.setPadding(dp(6), 0, dp(6), 0);
        root.addView(scroller(contextBar, BG),
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(58)));

        toolBar = new LinearLayout(this);
        toolBar.setGravity(Gravity.CENTER_VERTICAL);
        toolBar.setPadding(dp(6), 0, dp(6), 0);
        root.addView(scroller(toolBar, PANEL),
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(62)));

        setContentView(root);

        Doc restored = readDoc(autosaveFile());
        if (restored != null) canvas.setDoc(restored, -1);
        resetHistory();
        rebuildToolBar();
        rebuildContextBar();
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            writeFile(autosaveFile(), canvas.doc.serialize().getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            // autosave is best effort
        }
    }

    private File autosaveFile() {
        return new File(getFilesDir(), "autosave.json");
    }

    // ------------------------------------------------------------------ small UI helpers

    private int dp(float v) {
        return Math.round(v * density);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private HorizontalScrollView scroller(View content, int color) {
        HorizontalScrollView s = new HorizontalScrollView(this);
        s.setHorizontalScrollBarEnabled(false);
        s.setFillViewport(true);
        s.setBackgroundColor(color);
        s.addView(content, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT, HorizontalScrollView.LayoutParams.MATCH_PARENT));
        return s;
    }

    private static Drawable ripple() {
        return new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), null, null);
    }

    private ImageView iconButton(int icon, String description, View.OnClickListener click) {
        ImageView v = new ImageView(this);
        v.setImageDrawable(new Icons(icon, TEXT));
        v.setContentDescription(description);
        v.setPadding(dp(11), dp(11), dp(11), dp(11));
        v.setBackground(ripple());
        v.setOnClickListener(click);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(46), dp(46)));
        return v;
    }

    /** A button with a picture above a caption, as used in both bottom bars. */
    private LinearLayout barButton(Drawable picture, String caption, boolean active, View.OnClickListener click) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        b.setContentDescription(caption);
        ImageView image = new ImageView(this);
        image.setImageDrawable(picture);
        b.addView(image, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView text = new TextView(this);
        text.setText(caption);
        text.setTextSize(10.5f);
        text.setSingleLine(true);
        text.setTextColor(active ? ACCENT : MUTED);
        text.setPadding(0, dp(3), 0, 0);
        b.addView(text);
        if (active) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0x334C8DFF);
            bg.setCornerRadius(dp(10));
            b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), bg, null));
        } else {
            b.setBackground(ripple());
        }
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(64), dp(50));
        lp.leftMargin = lp.rightMargin = dp(1);
        b.setLayoutParams(lp);
        return b;
    }

    private void rebuildToolBar() {
        toolBar.removeAllViews();
        for (int i = 0; i < TOOLS.length; i++) {
            final int tool = TOOLS[i];
            boolean active = canvas.getTool() == tool;
            toolBar.addView(barButton(new Icons(TOOL_ICONS[i], active ? ACCENT : TEXT), TOOL_NAMES[i], active,
                    v -> chooseTool(tool)));
        }
    }

    private void chooseTool(int tool) {
        canvas.setTool(tool);
        rebuildToolBar();
        rebuildContextBar();
    }

    private void rebuildContextBar() {
        contextBar.removeAllViews();
        final Shape s = canvas.getSelected();
        if (s == null || s.type != Shape.LINE) {
            contextBar.addView(barButton(new Swatch(s != null ? s.fill : canvas.curFill, density), "Заливка",
                    false, v -> pickFill()));
        }
        int stroke = s != null ? (s.hasStroke() ? s.stroke : 0) : canvas.curStroke;
        contextBar.addView(barButton(new Swatch(stroke, density), "Контур", false, v -> pickStroke()));
        contextBar.addView(barButton(new Icons(Icons.SLIDERS, TEXT), "Параметры", false, v -> showParams()));
        if (s == null) return;
        if (s.type == Shape.TEXT) {
            contextBar.addView(barButton(new Icons(Icons.TEXT, TEXT), "Текст", false,
                    v -> showTextDialog(s.cx, s.cy, s)));
        }
        contextBar.addView(barButton(new Icons(Icons.DUPLICATE, TEXT), "Копия", false,
                v -> canvas.duplicateSelected()));
        contextBar.addView(barButton(new Icons(Icons.FLIP_H, TEXT), "Отразить", false,
                v -> canvas.flipSelected(true)));
        contextBar.addView(barButton(new Icons(Icons.FLIP_V, TEXT), "Отразить", false,
                v -> canvas.flipSelected(false)));
        contextBar.addView(barButton(new Icons(Icons.UP, TEXT), "Выше", false, v -> canvas.reorderSelected(1)));
        contextBar.addView(barButton(new Icons(Icons.DOWN, TEXT), "Ниже", false, v -> canvas.reorderSelected(-1)));
        contextBar.addView(barButton(new Icons(Icons.DELETE, 0xFFFF6B6B), "Удалить", false,
                v -> canvas.deleteSelected()));
    }

    // ------------------------------------------------------------------ canvas callbacks

    @Override
    public void onSelectionChanged() {
        rebuildContextBar();
    }

    @Override
    public void onDocChanged() {
        pushHistory();
    }

    @Override
    public void onTextRequested(float docX, float docY, Shape existing) {
        showTextDialog(docX, docY, existing);
    }

    @Override
    public void onToolChanged() {
        rebuildToolBar();
        rebuildContextBar();
    }

    // ------------------------------------------------------------------ undo / redo

    private void resetHistory() {
        history.clear();
        history.add(canvas.doc.serialize());
        historyPos = 0;
        updateHistoryButtons();
    }

    private void pushHistory() {
        String state = canvas.doc.serialize();
        if (historyPos >= 0 && history.get(historyPos).equals(state)) return;
        while (history.size() > historyPos + 1) history.remove(history.size() - 1);
        history.add(state);
        if (history.size() > MAX_HISTORY) history.remove(0);
        historyPos = history.size() - 1;
        updateHistoryButtons();
    }

    private void restoreHistory(int pos) {
        try {
            Shape sel = canvas.getSelected();
            int index = sel == null ? -1 : canvas.doc.shapes.indexOf(sel);
            canvas.setDoc(Doc.parse(history.get(pos)), index);
            historyPos = pos;
        } catch (JSONException e) {
            toast("Не удалось восстановить шаг");
        }
        updateHistoryButtons();
    }

    private void undo() {
        if (historyPos > 0) restoreHistory(historyPos - 1);
    }

    private void redo() {
        if (historyPos < history.size() - 1) restoreHistory(historyPos + 1);
    }

    private void updateHistoryButtons() {
        undoButton.setAlpha(historyPos > 0 ? 1f : 0.3f);
        redoButton.setAlpha(historyPos < history.size() - 1 ? 1f : 0.3f);
    }

    // ------------------------------------------------------------------ colours and parameters

    private void pickFill() {
        Shape s = canvas.getSelected();
        ColorPicker.show(this, "Заливка", s != null ? s.fill : canvas.curFill, "Без заливки", c -> {
            Shape sel = canvas.getSelected();
            if (sel != null) {
                if (c == 0 && !sel.hasStroke()) {
                    toast("У фигуры нет контура — без заливки она станет невидимой");
                    return;
                }
                sel.fill = c;
                canvas.changed();
            }
            canvas.curFill = c;
            rebuildContextBar();
        });
    }

    private void pickStroke() {
        Shape s = canvas.getSelected();
        int current = s != null ? s.stroke : canvas.curStroke;
        ColorPicker.show(this, "Контур", current, "Без контура", c -> {
            Shape sel = canvas.getSelected();
            if (sel != null) {
                if (c == 0 && !sel.hasFill()) {
                    toast("У фигуры нет заливки — без контура она станет невидимой");
                    return;
                }
                sel.stroke = c;
                if (c != 0 && sel.strokeWidth <= 0f) sel.strokeWidth = Math.max(canvas.curStrokeWidth, 8f);
                canvas.changed();
            }
            canvas.curStroke = c;
            if (c != 0 && canvas.curStrokeWidth <= 0f) canvas.curStrokeWidth = 8f;
            rebuildContextBar();
        });
    }

    private void addSlider(LinearLayout parent, final String label, final int min, int max, int value,
                           final OnValue onValue) {
        final TextView caption = new TextView(this);
        caption.setTextColor(TEXT);
        caption.setTextSize(14);
        value = Math.max(min, Math.min(max, value));
        caption.setText(label + ": " + value);
        caption.setPadding(dp(12), dp(10), dp(12), 0);
        parent.addView(caption);
        SeekBar bar = new SeekBar(this);
        bar.setMax(max - min);
        bar.setProgress(value - min);
        bar.setPadding(dp(20), dp(10), dp(20), dp(10));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                caption.setText(label + ": " + (progress + min));
                onValue.set(progress + min);
                canvas.invalidate();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        parent.addView(bar);
    }

    private void showParams() {
        final Shape s = canvas.getSelected();
        final String before = canvas.doc.serialize();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(8), dp(4), dp(8), dp(4));

        boolean strokeOnly = s != null && !s.hasFill();
        int width = Math.round(s != null ? (s.hasStroke() ? s.strokeWidth : 0f) : canvas.curStrokeWidth);
        addSlider(box, "Толщина контура", strokeOnly ? 1 : 0, 80, width, v -> {
            if (s != null) {
                s.strokeWidth = v;
                // Asking for a thicker outline on a shape without one implies wanting an outline.
                if (v > 0 && s.stroke == 0) s.stroke = canvas.curStroke != 0 ? canvas.curStroke : 0xFF14161A;
            }
            if (v > 0 || s == null) canvas.curStrokeWidth = v;
        });
        if (s != null) {
            addSlider(box, "Непрозрачность, %", 5, 100, Math.round(s.opacity * 100f), v -> s.opacity = v / 100f);
        }
        int tool = canvas.getTool();
        if (s != null ? s.type == Shape.RECT : tool == CanvasView.T_RECT) {
            float corner = s != null ? s.corner : canvas.curCorner;
            addSlider(box, "Скругление углов, %", 0, 100, Math.round(corner * 100f), v -> {
                canvas.curCorner = v / 100f;
                if (s != null) s.corner = v / 100f;
            });
        }
        if (s != null ? s.type == Shape.POLYGON : tool == CanvasView.T_POLYGON) {
            addSlider(box, "Количество углов", 3, 12, s != null ? s.sides : canvas.curSides, v -> {
                if (s != null) s.sides = v;
                if (s == null || v > 3) canvas.curSides = v;
            });
        }
        if (s != null ? s.type == Shape.STAR : tool == CanvasView.T_STAR) {
            addSlider(box, "Количество лучей", 3, 16, s != null ? s.sides : canvas.curRays, v -> {
                canvas.curRays = v;
                if (s != null) s.sides = v;
            });
            float inner = s != null ? s.inner : canvas.curInner;
            addSlider(box, "Глубина лучей, %", 10, 90, Math.round((1f - inner) * 100f), v -> {
                canvas.curInner = 1f - v / 100f;
                if (s != null) s.inner = 1f - v / 100f;
            });
        }

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(s != null ? "Параметры объекта" : "Параметры новых фигур")
                .setView(box)
                .setPositiveButton("Готово", null)
                .create();
        dialog.setOnDismissListener(d -> {
            if (!before.equals(canvas.doc.serialize())) canvas.changed();
            rebuildContextBar();
        });
        dialog.show();
        Window w = dialog.getWindow();
        if (w != null) {
            // Keep the artboard visible while the sliders are being dragged.
            w.setGravity(Gravity.BOTTOM);
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
    }

    // ------------------------------------------------------------------ text

    private void showTextDialog(final float x, final float y, final Shape existing) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Название или буква");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        if (existing != null) {
            input.setText(existing.text);
            input.setSelection(input.getText().length());
        }
        box.addView(input);
        final Spinner font = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Shape.FONT_NAMES);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        font.setAdapter(adapter);
        if (existing != null) font.setSelection(Math.max(0, Math.min(Shape.FONT_NAMES.length - 1, existing.font)));
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fp.topMargin = dp(8);
        box.addView(font, fp);
        LinearLayout styles = new LinearLayout(this);
        final CheckBox bold = new CheckBox(this);
        bold.setText("Жирный");
        final CheckBox italic = new CheckBox(this);
        italic.setText("Курсив");
        if (existing != null) {
            bold.setChecked(existing.bold);
            italic.setChecked(existing.italic);
        }
        styles.addView(bold);
        styles.addView(italic);
        box.addView(styles);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(existing == null ? "Новый текст" : "Изменить текст")
                .setView(box)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Готово", (d, w) -> {
                    String t = input.getText().toString().trim();
                    if (t.isEmpty()) return;
                    int f = Math.max(0, font.getSelectedItemPosition());
                    if (existing == null) {
                        canvas.addText(x, y, t, f, bold.isChecked(), italic.isChecked());
                    } else {
                        existing.text = t;
                        existing.font = f;
                        existing.bold = bold.isChecked();
                        existing.italic = italic.isChecked();
                        existing.fitText();
                        canvas.changed();
                    }
                })
                .create();
        Window w = dialog.getWindow();
        if (w != null) w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        dialog.show();
        input.requestFocus();
    }

    // ------------------------------------------------------------------ menu

    private void showMenu() {
        final String[] items = {
                "Новый логотип",
                "Мои проекты…",
                "Сохранить проект…",
                "Цвет фона…",
                canvas.showGrid ? "Скрыть сетку" : "Показать сетку",
                canvas.snapGrid ? "Привязка к сетке: вкл." : "Привязка к сетке: выкл.",
                "Показать весь холст",
                "Как пользоваться"};
        new AlertDialog.Builder(this).setItems(items, (d, which) -> {
            switch (which) {
                case 0:
                    newDoc();
                    break;
                case 1:
                    showProjects();
                    break;
                case 2:
                    saveProject();
                    break;
                case 3:
                    ColorPicker.show(this, "Фон холста", canvas.doc.background, "Прозрачный", c -> {
                        canvas.doc.background = c;
                        canvas.changed();
                    });
                    break;
                case 4:
                    canvas.showGrid = !canvas.showGrid;
                    canvas.invalidate();
                    break;
                case 5:
                    canvas.snapGrid = !canvas.snapGrid;
                    if (canvas.snapGrid) canvas.showGrid = true;
                    canvas.invalidate();
                    break;
                case 6:
                    canvas.fit();
                    break;
                default:
                    showHelp();
                    break;
            }
        }).show();
    }

    private void showHelp() {
        new AlertDialog.Builder(this)
                .setTitle("Как пользоваться")
                .setMessage("• Выберите фигуру внизу и проведите пальцем по холсту. Простое касание ставит "
                        + "фигуру стандартного размера.\n"
                        + "• «Кисть» рисует от руки, линия сглаживается сама.\n"
                        + "• «Выбор»: касание выделяет объект, перетаскивание двигает его. Угловые точки "
                        + "меняют размер пропорционально, боковые — растягивают, синяя точка сверху "
                        + "поворачивает.\n"
                        + "• Двумя пальцами — приближение и перемещение холста.\n"
                        + "• «Заливка», «Контур» и «Параметры» меняют выбранный объект, а без выделения — "
                        + "стиль новых фигур.\n"
                        + "• Двойное касание по тексту открывает его редактирование.\n"
                        + "• Кнопка со стрелкой вверху сохраняет PNG (с прозрачным фоном, если фон холста "
                        + "не задан) и векторный SVG.")
                .setPositiveButton("Понятно", null)
                .show();
    }

    private void newDoc() {
        if (canvas.doc.shapes.isEmpty()) {
            canvas.doc.name = "";
            return;
        }
        new AlertDialog.Builder(this)
                .setMessage("Начать новый логотип? Текущий рисунок будет очищен (шаг можно отменить).")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Начать", (d, w) -> {
                    canvas.setDoc(new Doc(), -1);
                    pushHistory();
                })
                .show();
    }

    // ------------------------------------------------------------------ projects

    private File projectsDir() {
        File d = new File(getFilesDir(), "projects");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    private static String fileName(String name) {
        String n = name.trim().replaceAll("[^\\p{L}\\p{N} _-]", "_");
        if (n.length() > 40) n = n.substring(0, 40).trim();
        return n.isEmpty() ? "logo" : n;
    }

    private void saveProject() {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(canvas.doc.name.isEmpty() ? "Мой логотип" : canvas.doc.name);
        input.setSelection(input.getText().length());
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
                .setTitle("Название проекта")
                .setView(box)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Сохранить", (d, w) -> {
                    String name = fileName(input.getText().toString());
                    canvas.doc.name = name;
                    try {
                        writeFile(new File(projectsDir(), name + ".json"),
                                canvas.doc.serialize().getBytes(StandardCharsets.UTF_8));
                        toast("Проект «" + name + "» сохранён");
                    } catch (IOException e) {
                        toast("Не удалось сохранить проект");
                    }
                })
                .show();
    }

    private void showProjects() {
        String[] files = projectsDir().list((dir, n) -> n.endsWith(".json"));
        if (files == null || files.length == 0) {
            toast("Сохранённых проектов пока нет");
            return;
        }
        Arrays.sort(files);
        final String[] names = new String[files.length];
        for (int i = 0; i < files.length; i++) names[i] = files[i].substring(0, files[i].length() - 5);
        new AlertDialog.Builder(this)
                .setTitle("Мои проекты")
                .setItems(names, (d, which) -> {
                    final String name = names[which];
                    final File f = new File(projectsDir(), name + ".json");
                    new AlertDialog.Builder(this)
                            .setTitle(name)
                            .setMessage("Открыть проект вместо текущего рисунка?")
                            .setNegativeButton("Отмена", null)
                            .setNeutralButton("Удалить", (d2, w2) -> {
                                if (f.delete()) toast("Проект удалён");
                            })
                            .setPositiveButton("Открыть", (d2, w2) -> {
                                Doc doc = readDoc(f);
                                if (doc == null) {
                                    toast("Не удалось открыть проект");
                                    return;
                                }
                                doc.name = name;
                                canvas.setDoc(doc, -1);
                                canvas.fit();
                                pushHistory();
                            })
                            .show();
                })
                .show();
    }

    private static Doc readDoc(File f) {
        if (!f.isFile()) return null;
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            return Doc.parse(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } catch (IOException | JSONException | RuntimeException e) {
            return null;
        }
    }

    private static void writeFile(File f, byte[] data) throws IOException {
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(data);
        }
    }

    // ------------------------------------------------------------------ layers

    private static String describe(Shape s) {
        switch (s.type) {
            case Shape.RECT:
                return "Прямоугольник";
            case Shape.ELLIPSE:
                return "Круг";
            case Shape.POLYGON:
                return s.sides == 3 ? "Треугольник" : "Многоугольник";
            case Shape.STAR:
                return "Звезда";
            case Shape.LINE:
                return "Линия";
            case Shape.PATH:
                return "Кисть";
            default:
                return "Текст «" + s.text + "»";
        }
    }

    private void showLayers() {
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(8), dp(8), dp(8), 0);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Слои")
                .setView(scroll)
                .setPositiveButton("Закрыть", null)
                .create();
        final Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            list.removeAllViews();
            final ArrayList<Shape> shapes = canvas.doc.shapes;
            if (shapes.isEmpty()) {
                TextView empty = new TextView(this);
                empty.setText("Пока нет объектов. Выберите инструмент внизу и нарисуйте что-нибудь.");
                empty.setTextColor(MUTED);
                empty.setPadding(dp(12), dp(12), dp(12), dp(12));
                list.addView(empty);
                return;
            }
            for (int i = shapes.size() - 1; i >= 0; i--) {
                final Shape s = shapes.get(i);
                final int index = i;
                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                if (s == canvas.getSelected()) {
                    GradientDrawable bg = new GradientDrawable();
                    bg.setColor(0x334C8DFF);
                    bg.setCornerRadius(dp(8));
                    row.setBackground(bg);
                }
                row.addView(iconButton(s.visible ? Icons.EYE : Icons.EYE_OFF, "Видимость", v -> {
                    s.visible = !s.visible;
                    canvas.changed();
                    refresh[0].run();
                }));
                TextView name = new TextView(this);
                name.setText(describe(s));
                name.setTextColor(s.visible ? TEXT : MUTED);
                name.setTextSize(15);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setGravity(Gravity.CENTER_VERTICAL);
                name.setPadding(dp(6), 0, dp(6), 0);
                name.setBackground(ripple());
                name.setOnClickListener(v -> {
                    chooseTool(CanvasView.T_SELECT);
                    canvas.select(s);
                    dialog.dismiss();
                });
                row.addView(name, new LinearLayout.LayoutParams(0, dp(46), 1f));
                row.addView(iconButton(Icons.UP, "Выше", v -> {
                    if (index + 1 >= shapes.size()) return;
                    shapes.set(index, shapes.get(index + 1));
                    shapes.set(index + 1, s);
                    canvas.changed();
                    refresh[0].run();
                }));
                row.addView(iconButton(Icons.DOWN, "Ниже", v -> {
                    if (index == 0) return;
                    shapes.set(index, shapes.get(index - 1));
                    shapes.set(index - 1, s);
                    canvas.changed();
                    refresh[0].run();
                }));
                list.addView(row);
            }
        };
        refresh[0].run();
        dialog.show();
    }

    // ------------------------------------------------------------------ export

    private void showExport() {
        if (canvas.doc.shapes.isEmpty()) {
            toast("Холст пуст — сначала нарисуйте логотип");
            return;
        }
        final String[] items = {
                "PNG 1024 × 1024 — в галерею",
                "PNG 2048 × 2048 — в галерею",
                "PNG 4096 × 4096 — в галерею",
                "SVG (вектор) — сохранить файл…",
                "Поделиться PNG…",
                "Поделиться SVG…"};
        new AlertDialog.Builder(this).setTitle("Экспорт").setItems(items, (d, which) -> {
            switch (which) {
                case 0:
                    exportPng(1024, false);
                    break;
                case 1:
                    exportPng(2048, false);
                    break;
                case 2:
                    exportPng(4096, false);
                    break;
                case 3:
                    saveWithPicker(svgBytes(), baseName() + ".svg", "image/svg+xml");
                    break;
                case 4:
                    exportPng(2048, true);
                    break;
                default:
                    share(svgBytes(), baseName() + ".svg", "image/svg+xml");
                    break;
            }
        }).show();
    }

    private String baseName() {
        return canvas.doc.name.isEmpty() ? "logo" : fileName(canvas.doc.name);
    }

    private byte[] svgBytes() {
        return SvgExporter.export(canvas.doc).getBytes(StandardCharsets.UTF_8);
    }

    private void exportPng(final int size, final boolean share) {
        final Doc snapshot;
        try {
            snapshot = Doc.parse(canvas.doc.serialize());
        } catch (JSONException e) {
            toast("Не удалось подготовить изображение");
            return;
        }
        final String name = baseName() + "_" + size + ".png";
        new Thread(() -> {
            try {
                Bitmap bitmap = snapshot.render(size);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                bitmap.recycle();
                final byte[] data = out.toByteArray();
                runOnUiThread(() -> {
                    if (share) share(data, name, "image/png");
                    else saveImage(data, name);
                });
            } catch (OutOfMemoryError e) {
                runOnUiThread(() -> toast("Не хватило памяти для " + size + " × " + size
                        + ". Попробуйте размер поменьше."));
            }
        }, "png-export").start();
    }

    private void saveImage(byte[] data, String name) {
        if (Build.VERSION.SDK_INT < 29) {
            // Older Android: let the user pick the place, which needs no storage permission.
            saveWithPicker(data, name, "image/png");
            return;
        }
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, "image/png");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/LogoStudio");
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = null;
        try {
            uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IOException("no uri");
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException("no stream");
                out.write(data);
            }
            values.clear();
            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(uri, values, null, null);
            toast("Сохранено в галерею: Pictures/LogoStudio/" + name);
        } catch (IOException | RuntimeException e) {
            if (uri != null) getContentResolver().delete(uri, null, null);
            toast("Не удалось сохранить в галерею");
        }
    }

    private void saveWithPicker(byte[] data, String name, String mime) {
        pendingFile = data;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mime);
        intent.putExtra(Intent.EXTRA_TITLE, name);
        try {
            startActivityForResult(intent, REQ_SAVE_FILE);
        } catch (RuntimeException e) {
            pendingFile = null;
            toast("На устройстве нет приложения для выбора места сохранения");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent result) {
        super.onActivityResult(requestCode, resultCode, result);
        if (requestCode != REQ_SAVE_FILE) return;
        byte[] data = pendingFile;
        pendingFile = null;
        if (resultCode != RESULT_OK || result == null || result.getData() == null || data == null) return;
        try (OutputStream out = getContentResolver().openOutputStream(result.getData())) {
            if (out == null) throw new IOException("no stream");
            out.write(data);
            toast("Файл сохранён");
        } catch (IOException | RuntimeException e) {
            toast("Не удалось сохранить файл");
        }
    }

    private void share(byte[] data, String name, String mime) {
        try {
            writeFile(new File(ShareProvider.dir(this), name), data);
        } catch (IOException e) {
            toast("Не удалось подготовить файл");
            return;
        }
        Uri uri = ShareProvider.uriFor(this, name);
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(mime);
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.setClipData(ClipData.newRawUri(name, uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(send, "Поделиться логотипом"));
        } catch (RuntimeException e) {
            toast("Нет приложения, которое может принять файл");
        }
    }

    // ------------------------------------------------------------------ colour swatch

    /** A round colour sample; "no colour" is shown as an empty circle crossed with a red line. */
    static final class Swatch extends Drawable {
        private final int color;
        private final float density;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Swatch(int color, float density) {
            this.color = color;
            this.density = density;
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            float r = Math.min(b.width(), b.height()) / 2f - density;
            float cx = b.exactCenterX(), cy = b.exactCenterY();
            if (color != 0) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(color | 0xFF000000);
                c.drawCircle(cx, cy, r, paint);
            } else {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(density * 2f);
                paint.setColor(0xFFFF5252);
                float k = r * 0.7071f;
                c.drawLine(cx - k, cy + k, cx + k, cy - k, paint);
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(density * 1.5f);
            paint.setColor(0xAAFFFFFF);
            c.drawCircle(cx, cy, r, paint);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
