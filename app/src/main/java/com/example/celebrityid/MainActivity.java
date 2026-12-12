package com.example.celebrityid;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import com.google.firebase.database.*;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    private static final int PAPER = 0xfff5f2e9;
    private static final int INK = 0xff15211f;
    private static final int MUTED = 0xff51655c;
    private static final int LIME = 0xffcff092;
    private static final int WHITE = Color.WHITE;
    private static final int PICK_SCAN = 20;
    private static final int PICK_AVATAR = 21;

    private enum Page { SCAN, CHATS, PROFILE, DIALOG, LOGIN }
    private record Person(String name, String bio, String avatar) {}

    private final Map<String, Person> people = new LinkedHashMap<>();
    private final ExecutorService photos = Executors.newFixedThreadPool(3);
    private final ExecutorService scans = Executors.newSingleThreadExecutor();
    private final LruCache<String, Bitmap> avatars = new LruCache<>(12);
    private final Handler connectionHandler = new Handler(Looper.getMainLooper());
    private final Runnable reconnectIfNeeded = this::reconnectIfNeeded;
    private final LruCache<String, Bitmap> catalogImages = new LruCache<>(4);
    private Page page = Page.SCAN;
    private Backend backend;
    private Recognition recognition;
    private String uid;
    private String peer;
    private String profileError = "";
    private ValueEventListener profileWatch;
    private ValueEventListener connectionWatch;
    private ValueEventListener messageWatch;
    private Query room;
    private boolean connected;
    private boolean loaded;
    private boolean saving;
    private boolean signingIn;
    private boolean scanning;
    private Bitmap newAvatar;
    private Bitmap scanPhoto;
    private String scanTitle = "Кто на фото?";
    private String scanDetail = "Загрузите портрет с одним хорошо видимым лицом.";
    private LinearLayout shell;
    private LinearLayout body;
    private LinearLayout chatRows;
    private TextView status;
    private TextView dialogName;
    private ImageView dialogAvatar;
    private ImageView profileAvatar;
    private EditText nameEdit;
    private EditText bioEdit;
    private TextView saveButton;
    private TextView profileStatus;
    private TextView loginStatus;
    private TextView loginButton;
    private TextView registerButton;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(INK);
        getWindow().setNavigationBarColor(PAPER);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        recognition = new Recognition(getAssets());
        backend = Backend.get(this);
        if (backend.auth.getCurrentUser() != null) {
            uid = backend.auth.getCurrentUser().getUid();
            observeAccount();
        }
        show(Page.SCAN);
    }

    @Override protected void onResume() {
        super.onResume();
        scheduleReconnect();
    }

    private void scheduleReconnect() {
        connectionHandler.removeCallbacks(reconnectIfNeeded);
        connectionHandler.postDelayed(reconnectIfNeeded, 2200);
    }

    private void reconnectIfNeeded() {
        if (uid != null && !connected && !saving) backend.reconnect();
    }

    private void show(Page next) {
        if (page == Page.DIALOG) detachDialog();
        if (page != Page.PROFILE && next == Page.PROFILE) newAvatar = null;
        page = next;
        shell = column();
        shell.setBackgroundColor(PAPER);
        shell.setFocusableInTouchMode(true);
        setContentView(shell);
        shell.requestFocus();
        LinearLayout bar = row();
        bar.setPadding(dp(20), 0, dp(18), 0);
        bar.setBackgroundColor(INK);
        TextView logo = label("Portrait ID", 23, WHITE, true);
        logo.setTypeface(Typeface.create("serif", Typeface.BOLD));
        bar.addView(logo, new LinearLayout.LayoutParams(0, -2, 1));
        status = label("", 10, LIME, true);
        bar.addView(status);
        onlineLabel();
        shell.addView(bar, new LinearLayout.LayoutParams(-1, dp(58)));
        body = column();
        shell.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        switch (page) {
            case SCAN -> scanScreen();
            case CHATS -> chatsScreen();
            case PROFILE -> profileScreen();
            case DIALOG -> dialogScreen();
            case LOGIN -> loginScreen();
        }
        if (page != Page.DIALOG && page != Page.LOGIN) {
            LinearLayout nav = row();
            nav.setBackgroundColor(WHITE);
            nav.setPadding(dp(8), dp(6), dp(8), dp(6));
            nav(nav, "Распознавание", Page.SCAN);
            nav(nav, "Чаты", Page.CHATS);
            nav(nav, "Профиль", Page.PROFILE);
            shell.addView(nav);
        }
    }

    private void onlineLabel() {
        if (status == null) return;
        status.setText(uid == null ? "ОФЛАЙН" : !connected ? "○  ПОДКЛЮЧЕНИЕ" :
                BuildConfig.LOCAL_FIREBASE ? "●  ЛОКАЛЬНЫЙ FIREBASE" : "●  FIREBASE");
    }

    private void nav(LinearLayout bar, String title, Page target) {
        TextView item = button(title, page == target ? INK : WHITE,
                page == target ? LIME : INK, () -> { if (page != target) show(target); });
        bar.addView(item, new LinearLayout.LayoutParams(0, dp(50), 1));
    }

    private void scanScreen() {
        LinearLayout content = scroll();
        title(content, "Распознавание", "Сравните портрет со встроенным каталогом. Фото остаётся на устройстве.");
        LinearLayout card = panel(INK);
        TextView mark = label("ЛОКАЛЬНЫЙ АНАЛИЗ", 11, LIME, true);
        mark.setLetterSpacing(0.13f);
        add(card, mark, 0);
        if (scanPhoto != null) {
            ImageView image = picture(16);
            image.setBackground(shape(0xff243c34, 16));
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setImageBitmap(scanPhoto);
            sized(card, image, dp(185), 12);
        }
        TextView result = label(scanTitle, 30, WHITE, false);
        result.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        add(card, result, 10);
        add(card, label(scanDetail, 15, 0xffdce7dc, false), 7);
        TextView choose = button("Выбрать фото", LIME, INK, () -> pick(PICK_SCAN));
        choose.setEnabled(!scanning);
        add(card, choose, 15);
        add(content, card, 18);
        TextView sample = button("Проверить на примере", WHITE, INK, () -> scan(null));
        sample.setEnabled(!scanning);
        add(content, sample, 9);
        add(content, label("Каталог · " + recognition.catalog.size() + " персон", 20, INK, true), 20);
        LinearLayout grid = row();
        for (int i = Math.min(2, recognition.catalog.size() - 2); i < Math.min(4, recognition.catalog.size()); i++) {
            Recognition.Celebrity person = recognition.catalog.get(i);
            LinearLayout tile = panel(WHITE);
            ImageView image = picture(12);
            try {
                Bitmap preview = catalogImages.get(person.portrait());
                if (preview == null) {
                    Bitmap portrait = Photos.asset(getAssets(), person.portrait());
                    int height = Math.min(portrait.getHeight(), portrait.getWidth() * 3 / 4);
                    preview = Bitmap.createBitmap(portrait, 0, 0, portrait.getWidth(), height);
                    catalogImages.put(person.portrait(), preview);
                }
                image.setImageBitmap(preview);
            }
            catch (Exception error) { android.util.Log.w("PortraitID", "Catalog image", error); }
            sized(tile, image, dp(100), 0);
            add(tile, label(person.name(), 15, INK, true), 8);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            params.rightMargin = dp(grid.getChildCount() == 0 ? 8 : 0);
            grid.addView(tile, params);
        }
        add(content, grid, 9);
        add(content, button("Весь каталог", WHITE, INK, () -> {
            String[] names = recognition.catalog.stream().map(Recognition.Celebrity::name).toArray(String[]::new);
            java.util.Arrays.sort(names, java.text.Collator.getInstance(java.util.Locale.forLanguageTag("ru")));
            new android.app.AlertDialog.Builder(this).setTitle("Знаменитости")
                    .setItems(names, null).setPositiveButton("Закрыть", null).show();
        }), 9);
    }

    private void scan(Uri uri) {
        if (scanning) return;
        scanning = true;
        scanPhoto = null;
        scanTitle = "Сравниваем портрет…";
        scanDetail = "Поиск лица и сравнение с каталогом.";
        show(Page.SCAN);
        scans.execute(() -> {
            Bitmap image = null;
            String title;
            String detail;
            try {
                image = uri == null ? Photos.asset(getAssets(), "obama2.jpg") : Photos.read(getContentResolver(), uri);
                int match = recognition.match(image).index();
                title = match < 0 ? "Совпадение не найдено" : recognition.catalog.get(match).name();
                detail = match < 0 ? "В каталоге нет уверенного кандидата." : recognition.catalog.get(match).description();
            } catch (IllegalArgumentException error) {
                title = "Проверьте портрет";
                detail = error.getMessage();
            } catch (Exception error) {
                android.util.Log.e("PortraitID", "Scan failed", error);
                title = "Фото не обработано";
                detail = "Попробуйте выбрать другой снимок.";
            }
            Bitmap result = image;
            String headline = title;
            String description = detail;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                scanPhoto = result;
                scanTitle = headline;
                scanDetail = description;
                scanning = false;
                if (page == Page.SCAN) show(Page.SCAN);
            });
        });
    }

    private void observeAccount() {
        profileWatch = watch(snapshot -> {
            people.clear();
            for (DataSnapshot entry : snapshot.getChildren()) {
                people.put(entry.getKey(), new Person(value(entry, "name", "Участник"),
                        value(entry, "bio", ""), value(entry, "avatarUrl", "")));
            }
            boolean initial = !loaded;
            loaded = true;
            profileError = "";
            if (page == Page.CHATS) fillChats();
            if (page == Page.DIALOG) fillDialogHeader();
            if (page == Page.PROFILE && nameEdit != null) {
                if (initial && !nameEdit.hasFocus() && !bioEdit.hasFocus()) loadProfileFields();
                refreshOwnAvatar();
            }
        }, error -> {
            profileError = error;
            if (page == Page.CHATS) fillChats();
            if (page == Page.PROFILE && profileStatus != null) profileStatus.setText(error);
        });
        backend.profiles.addValueEventListener(profileWatch);
        connectionWatch = watch(snapshot -> {
            connected = Boolean.TRUE.equals(snapshot.getValue(Boolean.class));
            onlineLabel();
            if (connected) connectionHandler.removeCallbacks(reconnectIfNeeded);
            else scheduleReconnect();
        }, this::toast);
        backend.online.addValueEventListener(connectionWatch);
    }

    private ValueEventListener watch(Consumer<DataSnapshot> update, Consumer<String> error) {
        return new ValueEventListener() {
            @Override public void onDataChange(DataSnapshot snapshot) {
                if (!isDestroyed()) update.accept(snapshot);
            }
            @Override public void onCancelled(DatabaseError failure) {
                if (!isDestroyed()) error.accept(failure.getMessage());
            }
        };
    }

    private String value(DataSnapshot entry, String key, String fallback) {
        String result = entry.child(key).getValue(String.class);
        return result == null ? fallback : result;
    }

    private Person person(String id) { return people.getOrDefault(id, new Person("Участник", "", "")); }

    private void chatsScreen() {
        LinearLayout content = scroll();
        title(content, "Чаты", "Выберите участника, чтобы открыть личный диалог.");
        if (uid == null) {
            loginPrompt(content);
            return;
        }
        chatRows = column();
        add(content, chatRows, 16);
        fillChats();
    }

    private void fillChats() {
        if (chatRows == null) return;
        chatRows.removeAllViews();
        for (Map.Entry<String, Person> entry : people.entrySet()) {
            String id = entry.getKey();
            if (id.equals(uid)) continue;
            Person person = entry.getValue();
            LinearLayout line = row();
            line.setPadding(dp(13), dp(10), dp(13), dp(10));
            line.setBackground(shape(WHITE, 18));
            ImageView avatar = picture(50);
            line.addView(avatar, new LinearLayout.LayoutParams(dp(50), dp(50)));
            loadAvatar(avatar, person);
            LinearLayout captions = column();
            captions.setPadding(dp(12), 0, dp(8), 0);
            add(captions, label(person.name(), 17, INK, true), 0);
            TextView subtitle = label(person.bio().isEmpty() ? "Личный диалог" : person.bio(), 13, MUTED, false);
            subtitle.setMaxLines(1);
            subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
            add(captions, subtitle, 3);
            line.addView(captions, new LinearLayout.LayoutParams(0, -2, 1));
            line.addView(label("›", 25, MUTED, false));
            line.setOnClickListener(v -> {
                peer = id;
                show(Page.DIALOG);
            });
            add(chatRows, line, 7);
        }
        if (chatRows.getChildCount() == 0) {
            String empty = loaded ? "Здесь появятся другие участники после сохранения их профиля." :
                    "Загружаем участников…";
            add(chatRows, label(profileError.isEmpty() ? empty : profileError, 15, MUTED, false), 5);
        }
    }

    private void dialogScreen() {
        LinearLayout head = row();
        head.setBackgroundColor(WHITE);
        head.setPadding(dp(10), dp(8), dp(14), dp(8));
        TextView back = button("‹", PAPER, INK, () -> show(Page.CHATS));
        back.setContentDescription("Назад к чатам");
        head.addView(back, new LinearLayout.LayoutParams(dp(47), dp(47)));
        dialogAvatar = picture(45);
        LinearLayout.LayoutParams face = new LinearLayout.LayoutParams(dp(45), dp(45));
        face.setMargins(dp(10), 0, dp(10), 0);
        head.addView(dialogAvatar, face);
        dialogName = label("", 19, INK, true);
        head.addView(dialogName, new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(head);
        fillDialogHeader();

        ScrollView scroll = new ScrollView(this);
        LinearLayout messages = column();
        messages.setPadding(dp(14), dp(12), dp(14), dp(12));
        scroll.addView(messages);
        body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        room = backend.dialog(uid, peer).limitToLast(100);
        messageWatch = watch(snapshot -> {
            messages.removeAllViews();
            if (!snapshot.hasChildren()) add(messages, label("Начните разговор первым сообщением.", 14, MUTED, false), 8);
            for (DataSnapshot item : snapshot.getChildren()) {
                boolean own = uid.equals(value(item, "sender", ""));
                TextView bubble = label(value(item, "body", ""), 16, INK, false);
                bubble.setPadding(dp(13), dp(9), dp(13), dp(9));
                bubble.setMaxWidth(getResources().getDisplayMetrics().widthPixels - dp(80));
                bubble.setBackground(shape(own ? LIME : WHITE, 15));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
                params.gravity = own ? Gravity.END : Gravity.START;
                params.topMargin = dp(7);
                messages.addView(bubble, params);
            }
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        }, error -> add(messages, label(error, 14, MUTED, false), 8));
        room.addValueEventListener(messageWatch);

        LinearLayout composer = row();
        composer.setBackgroundColor(WHITE);
        composer.setPadding(dp(8), dp(7), dp(8), dp(7));
        EditText text = input("Сообщение", 1000, InputType.TYPE_CLASS_TEXT);
        composer.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        TextView send = button("Отправить", INK, LIME, () -> {
            String message = text.getText().toString().trim();
            if (message.isEmpty()) return;
            if (!connected) { toast("Дождитесь подключения к Firebase."); return; }
            text.setText("");
            backend.send(uid, peer, message).addOnFailureListener(error -> {
                if (text.getText().length() == 0) text.setText(message);
                toast("Сообщение не отправлено. " + error.getLocalizedMessage());
            });
        });
        LinearLayout.LayoutParams spacing = new LinearLayout.LayoutParams(-2, -2);
        spacing.leftMargin = dp(7);
        composer.addView(send, spacing);
        body.addView(composer);
    }

    private void fillDialogHeader() {
        Person person = person(peer);
        dialogName.setText(person.name());
        loadAvatar(dialogAvatar, person);
    }

    private void detachDialog() {
        if (room != null && messageWatch != null) room.removeEventListener(messageWatch);
        room = null;
        messageWatch = null;
    }

    private void profileScreen() {
        LinearLayout content = scroll();
        title(content, "Профиль", "Имя и аватар видны другим участникам.");
        if (uid == null) {
            loginPrompt(content);
            return;
        }
        LinearLayout card = panel(WHITE);
        card.setFocusableInTouchMode(true);
        card.requestFocus();
        LinearLayout identity = row();
        profileAvatar = picture(66);
        identity.addView(profileAvatar, new LinearLayout.LayoutParams(dp(66), dp(66)));
        TextView choose = button("Выбрать аватар", PAPER, INK, () -> { if (!saving) pick(PICK_AVATAR); });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.leftMargin = dp(12);
        identity.addView(choose, params);
        add(card, identity, 0);
        nameEdit = input("Имя", 40, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        bioEdit = input("О себе", 120, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        add(card, label("Имя", 13, MUTED, true), 15);
        add(card, nameEdit, 4);
        add(card, label("О себе", 13, MUTED, true), 12);
        add(card, bioEdit, 4);
        saveButton = button("Сохранить профиль", INK, LIME, this::save);
        add(card, saveButton, 14);
        profileStatus = label(profileError, 13, MUTED, false);
        add(card, profileStatus, 6);
        add(content, card, 16);
        loadProfileFields();
        refreshOwnAvatar();
        updateSaving();
        add(content, button("Выйти из аккаунта", WHITE, INK, this::signOut), 10);
    }

    private void loadProfileFields() {
        Person me = person(uid);
        String email = backend.auth.getCurrentUser().getEmail();
        String demo = "anna@portraitid.example".equals(email) ? "Анна" :
                "mikhail@portraitid.example".equals(email) ? "Михаил" : "";
        nameEdit.setText(people.containsKey(uid) ? me.name() : BuildConfig.LOCAL_FIREBASE ? demo : "");
        bioEdit.setText(me.bio());
    }

    private void refreshOwnAvatar() {
        if (newAvatar == null) {
            loadAvatar(profileAvatar, person(uid));
        } else {
            profileAvatar.setTag(null);
            profileAvatar.clearColorFilter();
            profileAvatar.setImageBitmap(newAvatar);
        }
    }

    private void updateSaving() {
        saveButton.setEnabled(!saving);
        saveButton.setText(saving ? "Сохранение…" : "Сохранить профиль");
    }

    private void save() {
        if (saving) return;
        String name = nameEdit.getText().toString().trim();
        String bio = bioEdit.getText().toString().trim();
        if (name.isEmpty()) { nameEdit.setError("Введите имя"); return; }
        if (!connected || !loaded) {
            reconnectIfNeeded();
            toast("Дождитесь подключения к Firebase.");
            return;
        }
        String owner = uid;
        Bitmap avatar = newAvatar;
        saving = true;
        updateSaving();
        profileStatus.setText("Сохраняем изменения в Firebase.");
        photos.execute(() -> {
            try {
                backend.saveProfile(owner, name, bio, avatar).addOnCompleteListener(result ->
                        saved(result.isSuccessful() ? null : result.getException()));
            } catch (Exception error) {
                runOnUiThread(() -> saved(error));
            }
        });
    }

    private void saved(Exception error) {
        if (isDestroyed()) return;
        saving = false;
        if (error == null) newAvatar = null;
        else android.util.Log.e("PortraitID", "Profile write", error);
        String message = error == null ? "Профиль сохранён." : "Ошибка сохранения. " + error.getLocalizedMessage();
        if (page == Page.PROFILE) {
            refreshOwnAvatar();
            updateSaving();
            profileStatus.setText(message);
        } else toast(message);
    }
    private void loginPrompt(LinearLayout parent) {
        LinearLayout card = panel(WHITE);
        add(card, label("Войдите, чтобы переписываться и настроить свой профиль.", 16, INK, false), 0);
        add(card, button("Войти", INK, LIME, () -> show(Page.LOGIN)), 13);
        add(parent, card, 16);
    }

    private void loginScreen() {
        LinearLayout content = scroll();
        add(content, button("‹  К распознаванию", WHITE, INK, () -> show(Page.SCAN)), 0);
        sized(content, new View(this), dp(14), 0);
        title(content, "Вход", "Используйте аккаунт приложения для переписки.");
        LinearLayout card = panel(WHITE);
        EditText email = input("Электронная почта", 120, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText password = input("Пароль от шести символов", 128, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        add(card, email, 0);
        add(card, password, 8);
        loginButton = button("Войти", INK, LIME, () -> login(email.getText().toString(),
                password.getText().toString(), false, false));
        registerButton = button("Создать аккаунт", PAPER, INK, () -> login(email.getText().toString(),
                password.getText().toString(), true, false));
        loginStatus = label("", 14, MUTED, false);
        loginStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(card, loginButton, 11);
        add(card, registerButton, 8);
        add(card, loginStatus, 8);
        showLoginStatus(signingIn ? "Подключаемся…" : "");
        add(content, card, 14);
        if (BuildConfig.LOCAL_FIREBASE) {
            add(content, label("Учебные аккаунты", 19, INK, true), 18);
            add(content, button("Войти как Анна", WHITE, INK,
                    () -> login("anna@portraitid.example", "PortraitDemo-2026", false, true)), 8);
            add(content, button("Войти как Михаил", WHITE, INK,
                    () -> login("mikhail@portraitid.example", "PortraitDemo-2026", false, true)), 8);
        }
    }

    private void login(String address, String password, boolean register, boolean demo) {
        if (signingIn) return;
        String email = address.trim();
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches() || password.length() < 6) {
            showLoginStatus("Введите действительный адрес почты и пароль от шести символов.");
            return;
        }
        signingIn = true;
        showLoginStatus(register ? "Создаём аккаунт…" : "Выполняем вход…");
        (register ? backend.auth.createUserWithEmailAndPassword(email, password) :
                backend.auth.signInWithEmailAndPassword(email, password)).addOnCompleteListener(result -> {
            if (isDestroyed()) return;
            signingIn = false;
            if (!result.isSuccessful()) {
                if (!register && demo) login(email, password, true, true);
                else showLoginStatus(authError(result.getException()));
                return;
            }
            uid = result.getResult().getUser().getUid();
            observeAccount();
            show(Page.PROFILE);
        });
    }

    private void showLoginStatus(String message) {
        if (page != Page.LOGIN || loginStatus == null) return;
        loginStatus.setText(message);
        loginButton.setEnabled(!signingIn);
        registerButton.setEnabled(!signingIn);
    }

    private String authError(Exception failure) {
        if (failure instanceof com.google.firebase.FirebaseNetworkException) {
            return "Проверьте интернет и повторите попытку.";
        }
        if (failure instanceof com.google.firebase.auth.FirebaseAuthException authFailure) {
            return switch (authFailure.getErrorCode()) {
                case "ERROR_EMAIL_ALREADY_IN_USE" -> "Эта почта уже зарегистрирована. Используйте кнопку «Войти».";
                case "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL", "ERROR_USER_NOT_FOUND",
                     "ERROR_INVALID_LOGIN_CREDENTIALS" -> "Проверьте почту и пароль.";
                case "ERROR_WEAK_PASSWORD" -> "Выберите более надёжный пароль.";
                case "ERROR_OPERATION_NOT_ALLOWED" -> "Вход по почте отключён в настройках Firebase.";
                case "ERROR_TOO_MANY_REQUESTS" -> "Слишком много попыток. Попробуйте позже.";
                default -> "Не удалось выполнить запрос. Код Firebase: " + authFailure.getErrorCode();
            };
        }
        return "Не удалось выполнить запрос. Повторите попытку.";
    }

    private void detachAccount() {
        detachDialog();
        if (profileWatch != null) backend.profiles.removeEventListener(profileWatch);
        if (connectionWatch != null) backend.online.removeEventListener(connectionWatch);
        profileWatch = null;
        connectionWatch = null;
    }

    private void signOut() {
        if (saving) { toast("Дождитесь сохранения."); return; }
        detachAccount();
        backend.auth.signOut();
        uid = null;
        connected = false;
        loaded = false;
        people.clear();
        profileError = "";
        newAvatar = null;
        show(Page.LOGIN);
    }

    private void pick(int request) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        startActivityForResult(intent, request);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (request == PICK_SCAN) scan(uri);
        if (request == PICK_AVATAR) {
            String owner = uid;
            photos.execute(() -> {
                try {
                    Bitmap image = Photos.avatar(Photos.read(getContentResolver(), uri));
                    runOnUiThread(() -> {
                        if (isDestroyed() || owner == null || !owner.equals(uid) || page != Page.PROFILE) return;
                        newAvatar = image;
                        refreshOwnAvatar();
                        profileStatus.setText("Новый аватар готов к сохранению.");
                    });
                } catch (Exception error) {
                    runOnUiThread(() -> toast("Не удалось открыть выбранное фото."));
                }
            });
        }
    }

    private void loadAvatar(ImageView view, Person person) {
        String address = person.avatar();
        view.setContentDescription("Аватар: " + person.name());
        if (address.equals(view.getTag())) return;
        view.setTag(address);
        Bitmap cached = avatars.get(address);
        if (cached != null) {
            view.clearColorFilter();
            view.setImageBitmap(cached);
            return;
        }
        view.setImageResource(android.R.drawable.ic_menu_myplaces);
        view.setColorFilter(INK);
        if (address.isEmpty()) return;
        if (address.startsWith(Photos.INLINE_AVATAR) && address.length() <= 2048) {
            try {
                byte[] bytes = android.util.Base64.decode(
                        address.substring(Photos.INLINE_AVATAR.length()), android.util.Base64.NO_WRAP);
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
                if (bounds.outWidth < 1 || bounds.outHeight < 1 || bounds.outWidth > 64 || bounds.outHeight > 64) return;
                Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (bitmap == null) return;
                avatars.put(address, bitmap);
                view.clearColorFilter();
                view.setImageBitmap(bitmap);
            } catch (IllegalArgumentException ignored) {
                // A malformed profile picture keeps the default avatar.
            }
            return;
        }
        photos.execute(() -> {
            try {
                URL url = new URL(address);
                boolean local = BuildConfig.LOCAL_FIREBASE && url.getProtocol().equals("http")
                        && url.getHost().equals("10.0.2.2") && url.getPort() == 9199;
                boolean cloud = url.getProtocol().equals("https") && url.getHost().equals("firebasestorage.googleapis.com");
                if (!local && !cloud) return;
                HttpURLConnection request = (HttpURLConnection) url.openConnection();
                request.setInstanceFollowRedirects(false);
                request.setConnectTimeout(5000);
                request.setReadTimeout(6000);
                try (InputStream input = request.getInputStream();
                     java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream()) {
                    byte[] chunk = new byte[8192];
                    int count;
                    while ((count = input.read(chunk)) != -1) {
                        if (bytes.size() + count > 1_048_576) return;
                        bytes.write(chunk, 0, count);
                    }
                    byte[] data = bytes.toByteArray();
                    Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
                    if (bitmap == null) return;
                    avatars.put(address, bitmap);
                    runOnUiThread(() -> {
                        if (isDestroyed() || !address.equals(view.getTag())) return;
                        view.clearColorFilter();
                        view.setImageBitmap(bitmap);
                    });
                } finally {
                    request.disconnect();
                }
            } catch (Exception error) {
                android.util.Log.w("PortraitID", "Avatar unavailable", error);
                runOnUiThread(() -> { if (address.equals(view.getTag())) view.setTag(null); });
            }
        });
    }

    private ImageView picture(int radius) {
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackground(shape(0xffe6edda, radius));
        image.setClipToOutline(true);
        return image;
    }

    private LinearLayout scroll() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout content = column();
        content.setPadding(dp(18), dp(20), dp(18), dp(19));
        scroll.addView(content);
        return content;
    }

    private void title(LinearLayout parent, String title, String subtitle) {
        TextView header = label(title, 36, INK, false);
        header.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        add(parent, header, 0);
        add(parent, label(subtitle, 15, MUTED, false), 6);
    }

    private LinearLayout panel(int color) {
        LinearLayout card = column();
        card.setBackground(shape(color, 21));
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        return card;
    }

    private TextView button(String title, int background, int foreground, Runnable action) {
        TextView button = label(title, 14, foreground, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(46));
        button.setPadding(dp(9), dp(5), dp(9), dp(5));
        button.setBackground(shape(background, 14));
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private EditText input(String hint, int limit, int inputType) {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setInputType(inputType);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setTextSize(15);
        field.setHint(hint);
        field.setFilters(new InputFilter[] { new InputFilter.LengthFilter(limit) });
        field.setMinHeight(dp(47));
        field.setPadding(dp(12), dp(5), dp(12), dp(5));
        field.setBackground(shape(PAPER, 12));
        return field;
    }

    private TextView label(String value, int size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        return text;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private void add(LinearLayout parent, View child, int margin) { sized(parent, child, -2, margin); }

    private void sized(LinearLayout parent, View child, int height, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, height);
        params.topMargin = dp(margin);
        parent.addView(child, params);
    }

    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }

    private void toast(String message) {
        if (!isDestroyed()) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    @Override public void onBackPressed() {
        if (page == Page.DIALOG) show(Page.CHATS);
        else if (page != Page.SCAN) show(Page.SCAN);
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        connectionHandler.removeCallbacks(reconnectIfNeeded);
        detachAccount();
        photos.shutdown();
        scans.execute(recognition::close);
        scans.shutdown();
        super.onDestroy();
    }
}
