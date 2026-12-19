package com.antigem.notes;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class NotesActivity extends Activity {
    private static final int INK = Color.rgb(39, 48, 43);
    private static final int MUTED = Color.rgb(112, 123, 116);
    private static final int GREEN = Color.rgb(42, 111, 79);
    private static final int PAPER = Color.rgb(249, 248, 242);
    private static final int DARK_BG = Color.rgb(18, 24, 21);
    private static final int DARK_SURFACE = Color.rgb(29, 39, 34);
    private static final int DARK_MUTED = Color.rgb(169, 182, 174);
    private static final int DARK_GREEN = Color.rgb(123, 215, 163);
    private static final int[] COLORS = {0xFFFFFFFF, 0xFFFFF8D8, 0xFFE8F4E9, 0xFFEAF2FF, 0xFFF8E8EC, 0xFFF0EAFE};
    private static final String[] CATEGORIES = {"عام", "شخصي", "عمل", "دراسة", "أفكار"};
    private static final int EXPORT_REQUEST = 71;
    private static final int IMPORT_REQUEST = 72;
    private static final int ATTACHMENT_REQUEST = 73;
    private final ArrayList<Note> notes = new ArrayList<>();
    private SharedPreferences storage;
    private LinearLayout noteList;
    private EditText search;
    private Note editing;
    private EditText titleInput;
    private EditText bodyInput;
    private int section;
    private boolean loading;
    private boolean darkMode;
    private boolean showingSettings;
    private boolean restoringHistory;
    private String categoryFilter = "";
    private int sortMode;
    private long historyNoteId = -1;
    private EditHistory history = new EditHistory();
    private ImageView undoButton;
    private ImageView redoButton;
    private final ExecutorService thumbnails = Executors.newSingleThreadExecutor();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        storage = getSharedPreferences("daftari_notes", MODE_PRIVATE);
        darkMode = storage.getBoolean("dark_mode", false);
        applyWindowColors();
        loadNotes();
        section = state == null ? 0 : state.getInt("section", 0);
        categoryFilter = state == null ? "" : state.getString("category_filter", "");
        sortMode = state == null ? storage.getInt("sort_mode", 0) : state.getInt("sort_mode", storage.getInt("sort_mode", 0));
        Note restored = state == null ? null : findNote(state.getLong("editing_id", -1));
        if (restored != null) openEditor(restored);
        else if (state != null && state.getBoolean("settings")) showSettings();
        else showHome();
        acceptShared(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        acceptShared(intent);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        autoSave();
        out.putInt("section", section);
        out.putString("category_filter", categoryFilter);
        out.putInt("sort_mode", sortMode);
        out.putLong("editing_id", editing == null ? -1 : editing.id);
        out.putBoolean("settings", showingSettings);
        super.onSaveInstanceState(out);
    }

    @Override protected void onDestroy() {
        thumbnails.shutdownNow();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (editing != null) { finishEditor(); return; }
        if (showingSettings) { showHome(); return; }
        if (!categoryFilter.isEmpty()) { categoryFilter = ""; showHome(); return; }
        if (section != 0) { section = 0; showHome(); return; }
        super.onBackPressed();
    }

    private void applyWindowColors() {
        getWindow().setStatusBarColor(backgroundColor());
        getWindow().setNavigationBarColor(darkMode ? DARK_BG : Color.BLACK);
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            int flags = darkMode ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
    }

    private int backgroundColor() { return darkMode ? DARK_BG : PAPER; }
    private int surfaceColor() { return darkMode ? DARK_SURFACE : Color.WHITE; }
    private int surfaceAltColor() { return darkMode ? 0xFF293A31 : 0xFFE7ECE6; }
    private int inkColor() { return darkMode ? 0xFFEAF0EA : INK; }
    private int mutedColor() { return darkMode ? DARK_MUTED : MUTED; }
    private int greenColor() { return darkMode ? DARK_GREEN : GREEN; }
    private int noteColor(int color) {
        if (!darkMode) return color;
        return Color.rgb(18 + Color.red(color) / 14, 24 + Color.green(color) / 12, 21 + Color.blue(color) / 14);
    }
    private int onAccentColor() { return darkMode ? DARK_BG : Color.WHITE; }

    private void acceptShared(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) return;
        Note note = new Note();
        note.id = System.currentTimeMillis();
        note.updated = note.id;
        CharSequence value = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (value != null) note.body = value.toString();
        if (Intent.ACTION_SEND.equals(action)) {
            Parcelable stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream instanceof Uri) {
                rememberUri((Uri) stream);
                note.attachments.add(stream.toString());
            }
        } else {
            ArrayList<Uri> streams = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (streams != null) for (Uri stream : streams) {
                rememberUri(stream);
                note.attachments.add(stream.toString());
            }
        }
        if (note.body.length() == 0 && note.attachments.isEmpty()) return;
        note.title = note.attachments.isEmpty() ? "نص مستلم" : "مرفق جديد";
        notes.add(note);
        saveNotes();
        openEditor(note);
        intent.setAction("");
    }

    private void showHome() {
        editing = null;
        showingSettings = false;
        LinearLayout page = column();
        page.setPadding(dp(20), dp(26), dp(20), dp(12));
        page.setBackgroundColor(backgroundColor());
        page.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        LinearLayout header = row();
        LinearLayout names = column();
        names.addView(label("دفتري", 29, inkColor(), true));
        header.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView filter = iconButton(R.drawable.ic_filter, "تصفية حسب التصنيف");
        ImageView sort = iconButton(R.drawable.ic_sort, "فرز الملاحظات");
        ImageView tools = iconButton(R.drawable.ic_more, "الإعدادات والنسخ الاحتياطي");
        ImageView add = iconButton(R.drawable.ic_add, "ملاحظة جديدة");
        add.setBackground(round(greenColor(), 15));
        add.setColorFilter(onAccentColor());
        header.addView(filter, size(48, 48));
        header.addView(sort, size(48, 48));
        header.addView(tools, size(48, 48));
        header.addView(gap(5));
        header.addView(add, size(48, 48));
        filter.setOnClickListener(v -> showCategoryFilter());
        sort.setOnClickListener(v -> showSortMenu());
        tools.setOnClickListener(v -> homeMenu());
        add.setOnClickListener(v -> createNote());
        page.addView(header);

        LinearLayout tabs = row();
        String[] tabNames = {"الملاحظات", "الأرشيف", "السلة"};
        for (int i = 0; i < tabNames.length; i++) {
            final int selected = i;
            TextView tab = pill(tabNames[i], section == i ? greenColor() : surfaceAltColor(), section == i ? onAccentColor() : mutedColor());
            tab.setMinHeight(dp(48));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            params.setMargins(i == 0 ? 0 : dp(5), dp(18), i == 2 ? 0 : dp(5), dp(3));
            tabs.addView(tab, params);
            tab.setOnClickListener(v -> { section = selected; showHome(); });
        }
        page.addView(tabs);

        if (!categoryFilter.isEmpty()) {
            TextView selectedCategory = pill(categoryFilter + "  ×", surfaceAltColor(), greenColor());
            selectedCategory.setContentDescription("إلغاء تصفية " + categoryFilter);
            page.addView(selectedCategory);
            selectedCategory.setOnClickListener(v -> { categoryFilter = ""; showHome(); });
        }

        search = new EditText(this);
        search.setSingleLine(true);
        search.setTextSize(15);
        search.setHint("ابحث في ملاحظاتك…");
        search.setHintTextColor(mutedColor());
        search.setTextColor(inkColor());
        search.setPadding(dp(15), 0, dp(15), 0);
        search.setBackground(round(surfaceColor(), 15));
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(-1, dp(50));
        searchParams.topMargin = dp(13);
        page.addView(search, searchParams);

        ScrollView scroll = new ScrollView(this);
        noteList = column();
        noteList.setPadding(0, dp(16), 0, dp(5));
        scroll.addView(noteList);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) { renderNotes(); }
            public void afterTextChanged(Editable e) { }
        });
        setContentView(page);
        renderNotes();
    }

    private void renderNotes() {
        if (noteList == null || search == null) return;
        noteList.removeAllViews();
        String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        ArrayList<Note> ordered = new ArrayList<>(notes);
        Collections.sort(ordered, new Comparator<Note>() {
            public int compare(Note a, Note b) {
                if (section == 0 && a.pinned != b.pinned) return a.pinned ? -1 : 1;
                if (sortMode == 1) return Long.compare(a.updated, b.updated);
                if (sortMode == 2) return (a.title.isEmpty() ? "ملاحظة" : a.title).compareToIgnoreCase(b.title.isEmpty() ? "ملاحظة" : b.title);
                if (sortMode == 3) return Integer.compare(b.attachments.size(), a.attachments.size());
                return Long.compare(b.updated, a.updated);
            }
        });
        int count = 0;
        for (Note note : ordered) {
            if (!categoryFilter.isEmpty() && !categoryFilter.equals(note.category)) continue;
            if (!inSection(note) || !(note.title + " " + note.body + " " + note.category).toLowerCase(Locale.ROOT).contains(query)) continue;
            count++;
            LinearLayout card = column();
            card.setPadding(dp(17), dp(15), dp(17), dp(14));
            card.setBackground(round(noteColor(note.color), 18));
            LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
            cardParams.bottomMargin = dp(11);
            noteList.addView(card, cardParams);
            LinearLayout cardHeader = row();
            String title = note.title.isEmpty() ? "ملاحظة بدون عنوان" : note.title;
            cardHeader.addView(label(title, 17, inkColor(), true), new LinearLayout.LayoutParams(0, -2, 1));
            if (note.pinned && !note.archived && !note.trashed) cardHeader.addView(label("📌", 15, greenColor(), false));
            card.addView(cardHeader);
            TextView category = label("# " + note.category, 11, greenColor(), true);
            LinearLayout.LayoutParams categoryParams = new LinearLayout.LayoutParams(-1, -2);
            categoryParams.topMargin = dp(5);
            card.addView(category, categoryParams);
            TextView preview = label(note.body.replace('\n', ' '), 14, mutedColor(), false);
            preview.setMaxLines(3);
            LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(-1, -2);
            previewParams.topMargin = dp(7);
            card.addView(preview, previewParams);
            if (!note.attachments.isEmpty()) {
                TextView attachmentCount = label("📎 " + note.attachments.size() + " مرفق", 12, greenColor(), true);
                LinearLayout.LayoutParams attachmentParams = new LinearLayout.LayoutParams(-1, -2);
                attachmentParams.topMargin = dp(8);
                card.addView(attachmentCount, attachmentParams);
            }
            LinearLayout footer = row();
            footer.addView(label(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(note.updated)), 11, mutedColor(), false), new LinearLayout.LayoutParams(0, -2, 1));
            TextView more = label("⋮", 21, mutedColor(), true);
            footer.addView(more);
            more.setOnClickListener(v -> noteMenu(note));
            card.addView(footer);
            card.setOnClickListener(v -> openEditor(note));
            card.setOnLongClickListener(v -> { noteMenu(note); return true; });
        }
        if (count == 0) {
            String message = query.length() > 0 ? "لا توجد نتائج لهذا البحث" : section == 2 ? "سلة المحذوفات فارغة" : section == 1 ? "لا توجد ملاحظات مؤرشفة" : "ابدأ بملاحظتك الأولى";
            TextView empty = label(message, 15, mutedColor(), false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(48), 0, dp(48));
            noteList.addView(empty);
        }
    }

    private boolean inSection(Note note) {
        if (section == 1) return note.archived && !note.trashed;
        if (section == 2) return note.trashed;
        return !note.archived && !note.trashed;
    }

    private void createNote() {
        Note note = new Note();
        note.id = System.currentTimeMillis();
        note.updated = note.id;
        note.color = COLORS[0];
        notes.add(note);
        saveNotes();
        openEditor(note);
    }

    private void openEditor(Note note) {
        if (editing != null && editing != note) autoSave();
        editing = note;
        showingSettings = false;
        if (historyNoteId != note.id) {
            history = new EditHistory();
            historyNoteId = note.id;
        }
        loading = true;
        LinearLayout screen = column();
        screen.setBackgroundColor(surfaceColor());
        screen.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        LinearLayout toolbar = row();
        toolbar.setPadding(dp(10), dp(6), dp(10), dp(6));
        toolbar.setBackgroundColor(noteColor(note.color));
        ImageView back = iconButton(R.drawable.ic_back, "رجوع وحفظ");
        ImageView attach = iconButton(R.drawable.ic_attach, "إضافة صورة أو ملف");
        ImageView more = iconButton(R.drawable.ic_more, "خيارات الملاحظة");
        toolbar.addView(back, size(48, 48));
        toolbar.addView(label("دفتري", 18, inkColor(), true), new LinearLayout.LayoutParams(0, -2, 1));
        toolbar.addView(attach, size(48, 48));
        toolbar.addView(more, size(48, 48));
        screen.addView(toolbar);

        titleInput = new EditText(this);
        titleInput.setTextSize(22);
        titleInput.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        titleInput.setSingleLine(true);
        titleInput.setHint("عنوان الملاحظة");
        titleInput.setTextColor(inkColor());
        titleInput.setHintTextColor(mutedColor());
        titleInput.setIncludeFontPadding(true);
        titleInput.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        titleInput.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        titleInput.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        titleInput.setPadding(dp(22), dp(18), dp(22), dp(10));
        titleInput.setBackgroundColor(noteColor(note.color));
        titleInput.setMinHeight(dp(68));
        screen.addView(titleInput, new LinearLayout.LayoutParams(-1, -2));

        bodyInput = new PaperEditor(noteColor(note.color));
        bodyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        bodyInput.setHorizontallyScrolling(false);
        bodyInput.setGravity(Gravity.TOP | Gravity.START);
        bodyInput.setTextSize(bodyTextSize());
        bodyInput.setLineSpacing(dp(10), 1.15f);
        bodyInput.setHint("اكتب هنا…");
        bodyInput.setHintTextColor(mutedColor());
        bodyInput.setTextColor(inkColor());
        bodyInput.setIncludeFontPadding(true);
        bodyInput.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        bodyInput.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        bodyInput.setPadding(dp(22), dp(13), dp(34), dp(22));
        bodyInput.setBackgroundColor(noteColor(note.color));
        bodyInput.setMinLines(12);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(bodyInput, new ScrollView.LayoutParams(-1, -2));
        screen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        screen.addView(attachmentPanel(note));

        LinearLayout tools = row();
        tools.setPadding(dp(12), dp(5), dp(12), dp(5));
        tools.setBackgroundColor(backgroundColor());
        undoButton = iconButton(R.drawable.ic_undo, "تراجع");
        redoButton = iconButton(R.drawable.ic_redo, "إعادة");
        ImageView task = iconButton(R.drawable.ic_task, "إضافة مهمة أو تغيير إنجازها في السطر الحالي");
        ImageView palette = iconButton(R.drawable.ic_palette, "تغيير لون الورق");
        ImageView share = iconButton(R.drawable.ic_share, "مشاركة الملاحظة");
        tools.addView(undoButton, new LinearLayout.LayoutParams(0, dp(48), 1));
        tools.addView(redoButton, new LinearLayout.LayoutParams(0, dp(48), 1));
        tools.addView(task, new LinearLayout.LayoutParams(0, dp(48), 1));
        tools.addView(palette, new LinearLayout.LayoutParams(0, dp(48), 1));
        tools.addView(share, new LinearLayout.LayoutParams(0, dp(48), 1));
        screen.addView(tools);
        setContentView(screen);

        titleInput.setText(note.title);
        bodyInput.setText(note.body);
        loading = false;
        TextWatcher saver = new TextWatcher() {
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
                if (!loading && !restoringHistory) history.record(snapshot());
            }
            public void onTextChanged(CharSequence text, int start, int before, int count) { autoSave(); updateHistoryButtons(); }
            public void afterTextChanged(Editable e) { }
        };
        titleInput.addTextChangedListener(saver);
        bodyInput.addTextChangedListener(saver);
        back.setOnClickListener(v -> finishEditor());
        attach.setOnClickListener(v -> chooseAttachments());
        share.setOnClickListener(v -> shareNote());
        more.setOnClickListener(v -> editorMenu());
        undoButton.setOnClickListener(v -> restoreEdit(false));
        redoButton.setOnClickListener(v -> restoreEdit(true));
        task.setOnClickListener(v -> toggleTask());
        palette.setOnClickListener(v -> cycleColor());
        updateHistoryButtons();
    }

    private LinearLayout attachmentPanel(Note note) {
        LinearLayout panel = column();
        if (note.attachments.isEmpty()) {
            panel.setVisibility(View.GONE);
            return panel;
        }
        panel.setPadding(dp(12), dp(7), dp(12), dp(7));
        panel.setBackgroundColor(backgroundColor());
        LinearLayout header = row();
        header.addView(label("المرفقات · " + note.attachments.size(), 12, mutedColor(), false));
        panel.addView(header);
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout items = row();
        items.setPadding(0, dp(7), 0, dp(2));
        for (String value : note.attachments) {
            final String uriValue = value;
            Uri uri = Uri.parse(value);
            View preview = attachmentView(uri);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(76), dp(76));
            params.setMargins(dp(4), 0, dp(4), 0);
            items.addView(preview, params);
            preview.setOnClickListener(v -> openAttachment(uri));
            preview.setOnLongClickListener(v -> {
                showActionMenu("المرفق", new String[]{"فتح المرفق", "إزالة المرفق"}, which -> {
                    if (which == 0) openAttachment(uri);
                    else { note.attachments.remove(uriValue); note.updated = System.currentTimeMillis(); saveNotes(); openEditor(note); }
                });
                return true;
            });
        }
        scroll.addView(items);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, dp(88)));
        return panel;
    }

    private View attachmentView(Uri uri) {
        String type = attachmentType(uri);
        if (type != null && type.startsWith("image/")) {
            FrameLayout frame = new FrameLayout(this);
            TextView placeholder = label(fileName(uri), 11, mutedColor(), false);
            placeholder.setGravity(Gravity.CENTER);
            placeholder.setMaxLines(3);
            frame.setBackground(round(surfaceAltColor(), 12));
            frame.addView(placeholder, new FrameLayout.LayoutParams(-1, -1));
            ImageView image = new ImageView(this);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setContentDescription(fileName(uri));
            frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
            thumbnails.execute(() -> {
                Bitmap bitmap = thumbnail(uri);
                if (bitmap != null) image.post(() -> {
                    if (image.isAttachedToWindow()) image.setImageBitmap(bitmap);
                    else bitmap.recycle();
                });
            });
            return frame;
        }
        TextView file = label(fileName(uri), 11, inkColor(), true);
        file.setGravity(Gravity.CENTER);
        file.setMaxLines(3);
        file.setBackground(round(surfaceAltColor(), 12));
        return file;
    }

    private Bitmap thumbnail(Uri uri) {
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                if (input == null) return null;
                BitmapFactory.decodeStream(input, null, options);
            }
            if (options.outWidth <= 0 || options.outHeight <= 0) return null;
            options.inSampleSize = 1;
            while (options.outWidth / options.inSampleSize > 384 || options.outHeight / options.inSampleSize > 384) options.inSampleSize *= 2;
            options.inJustDecodeBounds = false;
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                return input == null ? null : BitmapFactory.decodeStream(input, null, options);
            }
        } catch (Exception error) { return null; }
    }

    private String attachmentType(Uri uri) {
        try { return getContentResolver().getType(uri); }
        catch (Exception error) { return null; }
    }

    private void chooseAttachments() {
        autoSave();
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(intent, ATTACHMENT_REQUEST);
    }

    private void openAttachment(Uri uri) {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        String type = attachmentType(uri);
        intent.setDataAndType(uri, type == null ? "*/*" : type);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(intent); }
        catch (Exception error) { Toast.makeText(this, "لا يوجد تطبيق لفتح هذا الملف", Toast.LENGTH_SHORT).show(); }
    }

    private String fileName(Uri uri) {
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) return cursor.getString(0);
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        String value = uri.getLastPathSegment();
        return value == null ? "ملف" : value;
    }

    private void rememberUri(Uri uri) {
        try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (Exception ignored) { }
    }

    private Note findNote(long id) {
        for (Note note : notes) if (note.id == id) return note;
        return null;
    }

    private EditHistory.Snapshot snapshot() {
        boolean titleFocused = titleInput.hasFocus();
        EditText target = titleFocused ? titleInput : bodyInput;
        return new EditHistory.Snapshot(titleInput.getText().toString(), bodyInput.getText().toString(), titleFocused, target.getSelectionStart());
    }

    private void restoreEdit(boolean forward) {
        if (editing == null) return;
        EditHistory.Snapshot previous = forward ? history.redo(snapshot()) : history.undo(snapshot());
        if (previous == null) return;
        restoringHistory = true;
        loading = true;
        try {
            titleInput.setText(previous.title);
            bodyInput.setText(previous.body);
            EditText target = previous.titleFocused ? titleInput : bodyInput;
            target.requestFocus();
            target.setSelection(Math.max(0, Math.min(previous.selection, target.length())));
        } finally {
            loading = false;
            restoringHistory = false;
        }
        autoSave();
        updateHistoryButtons();
    }

    private void updateHistoryButtons() {
        if (undoButton == null || redoButton == null) return;
        undoButton.setEnabled(history.canUndo());
        redoButton.setEnabled(history.canRedo());
        undoButton.setAlpha(history.canUndo() ? 1f : 0.3f);
        redoButton.setAlpha(history.canRedo() ? 1f : 0.3f);
    }

    private void toggleTask() {
        if (editing == null) return;
        int selection = Math.max(0, bodyInput.getSelectionStart());
        String content = bodyInput.getText().toString();
        int start = selection == 0 ? 0 : content.lastIndexOf('\n', selection - 1) + 1;
        boolean unchecked = content.startsWith("☐ ", start);
        boolean checked = content.startsWith("☑ ", start);
        String marker = unchecked ? "☑ " : "☐ ";
        bodyInput.getText().replace(start, start + (unchecked || checked ? 2 : 0), marker);
        bodyInput.requestFocus();
        bodyInput.setSelection(Math.min(bodyInput.length(), Math.max(start + 2, selection + (unchecked || checked ? 0 : 2))));
    }

    private void showCategoryFilter() {
        String[] options = new String[CATEGORIES.length + 1];
        options[0] = "كل التصنيفات";
        System.arraycopy(CATEGORIES, 0, options, 1, CATEGORIES.length);
        showActionMenu("التصنيفات", options, which -> {
            categoryFilter = which == 0 ? "" : CATEGORIES[which - 1];
            showHome();
        });
    }

    private void showSortMenu() {
        showActionMenu("فرز الملاحظات", new String[]{"الأحدث أولًا", "الأقدم أولًا", "حسب العنوان", "الأكثر مرفقات"}, which -> {
            sortMode = which;
            storage.edit().putInt("sort_mode", sortMode).apply();
            showHome();
        });
    }

    private void autoSave() {
        if (loading || editing == null) return;
        if (!editing.title.equals(titleInput.getText().toString()) || !editing.body.equals(bodyInput.getText().toString())) {
            editing.title = titleInput.getText().toString();
            editing.body = bodyInput.getText().toString();
            editing.updated = System.currentTimeMillis();
            saveNotes();
        }
    }

    private void finishEditor() {
        autoSave();
        ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(bodyInput == null ? getWindow().getDecorView().getWindowToken() : bodyInput.getWindowToken(), 0);
        editing = null;
        historyNoteId = -1;
        history = new EditHistory();
        titleInput = null;
        bodyInput = null;
        showHome();
    }

    private void cycleColor() {
        if (editing == null) return;
        int index = 0;
        for (int i = 0; i < COLORS.length; i++) if (COLORS[i] == editing.color) index = i;
        editing.color = COLORS[(index + 1) % COLORS.length];
        editing.updated = System.currentTimeMillis();
        saveNotes();
        openEditor(editing);
    }

    private void showCategoryMenu(Note note) {
        showActionMenu("تصنيف الملاحظة", CATEGORIES, which -> {
            note.category = CATEGORIES[which];
            note.updated = System.currentTimeMillis();
            saveNotes();
            openEditor(note);
        });
    }

    private void pasteText() {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard != null && clipboard.hasPrimaryClip() && clipboard.getPrimaryClip().getItemCount() > 0) {
            CharSequence value = clipboard.getPrimaryClip().getItemAt(0).coerceToText(this);
            int start = Math.max(0, bodyInput.getSelectionStart());
            int end = Math.max(0, bodyInput.getSelectionEnd());
            bodyInput.getText().replace(Math.min(start, end), Math.max(start, end), value == null ? "" : value);
        } else Toast.makeText(this, "الحافظة فارغة", Toast.LENGTH_SHORT).show();
    }

    private void shareNote() {
        autoSave();
        Intent send = new Intent(editing.attachments.isEmpty() ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
        send.setType(editing.attachments.isEmpty() ? "text/plain" : "*/*");
        send.putExtra(Intent.EXTRA_TEXT, editing.title + (editing.title.isEmpty() ? "" : "\n") + editing.body);
        if (!editing.attachments.isEmpty()) {
            ArrayList<Uri> streams = new ArrayList<>();
            for (String value : editing.attachments) streams.add(Uri.parse(value));
            send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, streams);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        startActivity(Intent.createChooser(send, "مشاركة الملاحظة"));
    }

    private void homeMenu() {
        showActionMenu("أدوات دفتري", new String[]{"الإعدادات", "نسخ احتياطي للملاحظات", "استعادة نسخة احتياطية"}, which -> {
            if (which == 0) showSettings();
            else if (which == 1) exportNotes();
            else importNotes();
        });
    }

    private void noteMenu(Note note) {
        ArrayList<String> actions = new ArrayList<>();
        if (note.trashed) {
            actions.add("استعادة الملاحظة"); actions.add("حذف نهائي");
        } else {
            actions.add("تعديل"); actions.add(note.pinned ? "إلغاء التثبيت" : "تثبيت بالأعلى");
            actions.add(note.archived ? "إلغاء الأرشفة" : "أرشفة"); actions.add("نقل إلى المحذوفات");
        }
        String[] labels = actions.toArray(new String[0]);
        showActionMenu("خيارات الملاحظة", labels, which -> {
            if (note.trashed && which == 0) { note.trashed = false; note.archived = false; saveNotes(); renderNotes(); }
            else if (note.trashed) confirmDeleteForever(note);
            else if (which == 0) openEditor(note);
            else if (which == 1) { note.pinned = !note.pinned; saveNotes(); renderNotes(); }
            else if (which == 2) { note.archived = !note.archived; saveNotes(); renderNotes(); }
            else { note.trashed = true; note.pinned = false; saveNotes(); renderNotes(); }
        });
    }

    private void editorMenu() {
        if (editing == null) return;
        autoSave();
        final Note note = editing;
        if (note.trashed) {
            showActionMenu("الملاحظة", new String[]{"استعادة", "حذف نهائي"}, which -> {
                if (which == 0) { note.trashed = false; note.archived = false; saveNotes(); finishEditor(); }
                else confirmDeleteForever(note);
            });
            return;
        }
        String[] options = {"نسخ", "لصق", "التصنيف: " + note.category, "لون الورقة",
                note.pinned ? "إلغاء التثبيت" : "تثبيت", note.archived ? "إلغاء الأرشفة" : "أرشفة", "نقل للسلة"};
        showActionMenu("الملاحظة", options, which -> {
            if (editing != note) return;
            if (which == 0) copyText(note.title + (note.title.isEmpty() ? "" : "\n") + note.body);
            else if (which == 1) pasteText();
            else if (which == 2) showCategoryMenu(note);
            else if (which == 3) cycleColor();
            else if (which == 4) { note.pinned = !note.pinned; saveNotes(); }
            else if (which == 5) { note.archived = !note.archived; saveNotes(); finishEditor(); }
            else { note.trashed = true; note.pinned = false; saveNotes(); finishEditor(); }
        });
    }

    private void confirmDeleteForever(Note note) {
        LinearLayout content = column();
        content.setPadding(dp(22), dp(20), dp(22), dp(12));
        content.setBackground(round(surfaceColor(), 22));
        content.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        content.addView(label("حذف الملاحظة", 20, inkColor(), true));
        TextView message = label("سيتم حذف هذه الملاحظة نهائيًا ولا يمكن استعادتها.", 14, mutedColor(), false);
        LinearLayout.LayoutParams messageParams = new LinearLayout.LayoutParams(-1, -2);
        messageParams.topMargin = dp(12);
        content.addView(message, messageParams);
        LinearLayout buttons = row();
        TextView cancel = pill("إلغاء", surfaceAltColor(), mutedColor());
        TextView delete = pill("حذف نهائي", 0xFFE56B6F, Color.WHITE);
        buttons.addView(cancel, new LinearLayout.LayoutParams(0, dp(46), 1));
        buttons.addView(gap(8));
        buttons.addView(delete, new LinearLayout.LayoutParams(0, dp(46), 1));
        LinearLayout.LayoutParams buttonsParams = new LinearLayout.LayoutParams(-1, -2);
        buttonsParams.topMargin = dp(18);
        content.addView(buttons, buttonsParams);
        final Dialog dialog = new AlertDialog.Builder(this).setView(content).create();
        cancel.setOnClickListener(v -> dialog.dismiss());
        delete.setOnClickListener(v -> {
            notes.remove(note); saveNotes(); dialog.dismiss();
            if (editing == note) finishEditor(); else renderNotes();
        });
        dialog.show();
        if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
    }

    private void copyText(String value) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("ملاحظة", value));
        Toast.makeText(this, "تم النسخ", Toast.LENGTH_SHORT).show();
    }

    private void showSettings() {
        showingSettings = true;
        LinearLayout page = column();
        page.setPadding(dp(20), dp(27), dp(20), dp(14));
        page.setBackgroundColor(backgroundColor());
        page.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        LinearLayout header = row();
        TextView back = pill("‹", surfaceAltColor(), greenColor());
        header.addView(back, size(45, 45));
        header.addView(gap(10));
        header.addView(label("الإعدادات", 26, inkColor(), true));
        page.addView(header);
        back.setOnClickListener(v -> showHome());

        TextView appearance = label("المظهر والنص", 14, greenColor(), true);
        appearance.setPadding(0, dp(28), 0, dp(10));
        page.addView(appearance);
        LinearLayout fontRow = settingRow("حجم خط الملاحظات", fontSizeName());
        page.addView(fontRow, new LinearLayout.LayoutParams(-1, dp(66)));
        fontRow.setOnClickListener(v -> showFontSizeMenu());
        LinearLayout darkRow = settingRow("الوضع الليلي", darkMode ? "مفعّل" : "متوقف");
        page.addView(darkRow, new LinearLayout.LayoutParams(-1, dp(66)));
        darkRow.setOnClickListener(v -> {
            darkMode = !darkMode;
            storage.edit().putBoolean("dark_mode", darkMode).apply();
            applyWindowColors();
            showSettings();
        });

        TextView data = label("البيانات", 14, greenColor(), true);
        data.setPadding(0, dp(25), 0, dp(10));
        page.addView(data);
        LinearLayout export = settingRow("نسخ احتياطي للملاحظات", "حفظ ملف على الجهاز");
        LinearLayout restore = settingRow("استعادة نسخة احتياطية", "إضافة ملاحظات من ملف");
        page.addView(export, new LinearLayout.LayoutParams(-1, dp(66)));
        page.addView(restore, new LinearLayout.LayoutParams(-1, dp(66)));
        export.setOnClickListener(v -> exportNotes());
        restore.setOnClickListener(v -> importNotes());

        TextView note = label("تُحفظ الملاحظات داخل الجهاز دون حساب أو اتصال بالإنترنت.\nيمكنك مشاركة أي ملاحظة من شاشة التحرير.", 13, mutedColor(), false);
        note.setPadding(dp(4), dp(28), dp(4), 0);
        page.addView(note);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(page);
        setContentView(scroll);
    }

    private LinearLayout settingRow(String title, String detail) {
        LinearLayout row = column();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(17), dp(8), dp(17), dp(8));
        row.setBackground(round(surfaceColor(), 15));
        row.addView(label(title, 16, inkColor(), true));
        row.addView(label(detail, 12, mutedColor(), false));
        return row;
    }

    private void showFontSizeMenu() {
        showActionMenu("حجم خط الملاحظات", new String[]{"صغير", "متوسط", "كبير"}, which -> {
            int[] sizes = {16, 18, 21};
            storage.edit().putInt("body_size", sizes[which]).apply();
            showSettings();
        });
    }

    private float bodyTextSize() {
        return storage.getInt("body_size", 18);
    }

    private String fontSizeName() {
        int size = storage.getInt("body_size", 18);
        return size <= 16 ? "صغير" : size >= 21 ? "كبير" : "متوسط";
    }

    private interface MenuAction { void run(int index); }

    private void showActionMenu(String title, String[] options, MenuAction action) {
        LinearLayout content = column();
        content.setPadding(dp(18), dp(18), dp(18), dp(12));
        content.setBackground(round(surfaceColor(), 22));
        content.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        TextView heading = label(title, 20, inkColor(), true);
        heading.setPadding(dp(4), dp(2), dp(4), dp(13));
        content.addView(heading);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        final Dialog dialog = new AlertDialog.Builder(this).setView(scroll).create();
        for (int i = 0; i < options.length; i++) {
            final int selected = i;
            TextView item = label(options[i], 16, inkColor(), false);
            item.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
            item.setPadding(dp(16), dp(5), dp(16), dp(5));
            item.setMinHeight(dp(52));
            item.setBackground(round(surfaceAltColor(), 14));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.bottomMargin = dp(8);
            content.addView(item, params);
            item.setOnClickListener(v -> { dialog.dismiss(); action.run(selected); });
        }
        dialog.setOnShowListener(v -> {
            if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        });
        dialog.show();
    }

    private void exportNotes() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE, "daftari-backup.json");
        startActivityForResult(intent, EXPORT_REQUEST);
    }

    private void importNotes() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, IMPORT_REQUEST);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        try {
            if (requestCode == ATTACHMENT_REQUEST) {
                if (editing == null) return;
                ArrayList<Uri> selected = new ArrayList<>();
                if (data.getClipData() != null) {
                    for (int i = 0; i < data.getClipData().getItemCount(); i++) selected.add(data.getClipData().getItemAt(i).getUri());
                } else if (data.getData() != null) {
                    selected.add(data.getData());
                }
                for (Uri uri : selected) {
                    rememberUri(uri);
                    String value = uri.toString();
                    if (!editing.attachments.contains(value)) editing.attachments.add(value);
                }
                editing.updated = System.currentTimeMillis();
                saveNotes();
                openEditor(editing);
            } else if (requestCode == EXPORT_REQUEST && data.getData() != null) {
                Uri uri = data.getData();
                OutputStream out = getContentResolver().openOutputStream(uri);
                if (out != null) { out.write(encodeNotes().toString(2).getBytes("UTF-8")); out.close(); }
                Toast.makeText(this, "تم حفظ النسخة الاحتياطية", Toast.LENGTH_SHORT).show();
            } else if (requestCode == IMPORT_REQUEST && data.getData() != null) {
                Uri uri = data.getData();
                BufferedReader reader = new BufferedReader(new InputStreamReader(getContentResolver().openInputStream(uri), "UTF-8"));
                StringBuilder json = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) json.append(line);
                reader.close();
                JSONArray imported = new JSONArray(json.toString());
                for (int i = 0; i < imported.length(); i++) {
                    JSONObject item = imported.getJSONObject(i);
                    Note note = fromJson(item);
                    note.id = System.currentTimeMillis() + i;
                    notes.add(note);
                }
                saveNotes(); showHome();
                Toast.makeText(this, "تم استيراد الملاحظات", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception error) {
            Toast.makeText(this, "تعذّر إكمال العملية", Toast.LENGTH_LONG).show();
        }
    }

    private JSONArray encodeNotes() {
        JSONArray result = new JSONArray();
        for (Note note : notes) result.put(toJson(note));
        return result;
    }

    private JSONObject toJson(Note note) {
        JSONObject item = new JSONObject();
        try {
            item.put("id", note.id); item.put("title", note.title); item.put("body", note.body);
            item.put("updated", note.updated); item.put("color", note.color); item.put("pinned", note.pinned);
            item.put("archived", note.archived); item.put("trashed", note.trashed);
            item.put("category", note.category);
            JSONArray attachments = new JSONArray();
            for (String value : note.attachments) attachments.put(value);
            item.put("attachments", attachments);
        } catch (Exception ignored) { }
        return item;
    }

    private Note fromJson(JSONObject item) {
        Note note = new Note();
        note.id = item.optLong("id", System.currentTimeMillis());
        note.title = item.optString("title", ""); note.body = item.optString("body", "");
        note.updated = item.optLong("updated", note.id); note.color = item.optInt("color", COLORS[0]);
        note.pinned = item.optBoolean("pinned", false); note.archived = item.optBoolean("archived", false);
        note.trashed = item.optBoolean("trashed", false);
        note.category = item.optString("category", "عام");
        JSONArray attachments = item.optJSONArray("attachments");
        if (attachments != null) for (int i = 0; i < attachments.length(); i++) note.attachments.add(attachments.optString(i));
        return note;
    }

    private void loadNotes() {
        try {
            JSONArray data = new JSONArray(storage.getString("items", "[]"));
            for (int i = 0; i < data.length(); i++) notes.add(fromJson(data.getJSONObject(i)));
        } catch (Exception ignored) { }
    }

    private void saveNotes() {
        storage.edit().putString("items", encodeNotes().toString()).apply();
    }

    private LinearLayout column() { LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); return v; }
    private LinearLayout row() { LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.HORIZONTAL); v.setGravity(Gravity.CENTER_VERTICAL); return v; }
    private LinearLayout.LayoutParams size(int width, int height) { return new LinearLayout.LayoutParams(dp(width), dp(height)); }
    private View gap(int width) { View v = new View(this); v.setLayoutParams(new LinearLayout.LayoutParams(dp(width), 1)); return v; }
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private TextView label(String value, float size, int color, boolean bold) {
        TextView v = new TextView(this); v.setText(value); v.setTextSize(size); v.setTextColor(color); v.setGravity(Gravity.RIGHT);
        v.setIncludeFontPadding(true);
        v.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        v.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        if (bold) v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return v;
    }
    private TextView pill(String value, int color, int textColor) {
        TextView v = new TextView(this); v.setText(value); v.setTextColor(textColor); v.setTextSize(15); v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        v.setGravity(Gravity.CENTER); v.setPadding(dp(12), dp(7), dp(12), dp(7)); v.setBackground(round(color, 15));
        v.setIncludeFontPadding(false);
        v.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        v.setClickable(true); v.setFocusable(true); return v;
    }
    private GradientDrawable round(int color, float radius) {
        GradientDrawable drawable = new GradientDrawable(); drawable.setColor(color); drawable.setCornerRadius(dp(radius)); return drawable;
    }

    private ImageView iconButton(int resource, String description) {
        ImageView button = new ImageView(this);
        button.setImageResource(resource);
        button.setColorFilter(greenColor());
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setPadding(dp(12), dp(12), dp(12), dp(12));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(darkMode ? 0x337BD7A3 : 0x222A6F4F), round(Color.TRANSPARENT, 14), round(Color.WHITE, 14)));
        button.setContentDescription(description);
        if (android.os.Build.VERSION.SDK_INT >= 26) button.setTooltipText(description);
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    private class PaperEditor extends EditText {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect bounds = new Rect();
        PaperEditor(int pageColor) { super(NotesActivity.this); setBackgroundColor(pageColor); }
        @Override protected void onDraw(Canvas canvas) {
            if (getLayout() != null) {
                paint.setStrokeWidth(Math.max(1f, dp(0.5f)));
                paint.setColor(darkMode ? 0xFF35483D : 0xFFE1EAE4);
                int lastBaseline = 0;
                int descent = getPaint().getFontMetricsInt().descent;
                for (int index = 0; index < getLineCount(); index++) {
                    lastBaseline = getLineBounds(index, bounds);
                    float line = lastBaseline + descent + dp(3);
                    canvas.drawLine(dp(16), line, getWidth() - dp(16), line, paint);
                }
                for (float line = lastBaseline + descent + dp(3) + getLineHeight(); line < getHeight(); line += getLineHeight()) {
                    canvas.drawLine(dp(16), line, getWidth() - dp(16), line, paint);
                }
            }
            super.onDraw(canvas);
        }
    }

    private static class Note {
        long id;
        String title = "";
        String body = "";
        String category = "عام";
        long updated;
        int color = Color.WHITE;
        boolean pinned;
        boolean archived;
        boolean trashed;
        ArrayList<String> attachments = new ArrayList<>();
    }
}
