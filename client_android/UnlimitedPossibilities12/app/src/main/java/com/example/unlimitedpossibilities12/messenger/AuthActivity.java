package com.example.unlimitedpossibilities12.messenger;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.example.unlimitedpossibilities12.R;
import com.example.unlimitedpossibilities12.api.ApiClient;
import com.example.unlimitedpossibilities12.api.ApiService;
import com.example.unlimitedpossibilities12.api.App;
import com.example.unlimitedpossibilities12.api.AuthToken;
import com.example.unlimitedpossibilities12.api.LoginRequest;
import com.example.unlimitedpossibilities12.api.User;
import com.example.unlimitedpossibilities12.messenger.notife.CallService;
import com.example.unlimitedpossibilities12.messenger.notife.PushMessagingService;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.RequestBody;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/**
 * Вход в мессенджер — первый экран приложения.
 *
 * Прежде приложение открывалось страницей с тремя разделами, а поля логина и
 * кнопка создания пользователя висели в шапке списка чатов и были видны даже
 * тому, кто уже вошёл. Теперь как в любом мессенджере: при запуске либо этот
 * экран, либо сразу чаты, если сессия ещё жива.
 *
 * Регистрация — вторая вкладка того же экрана, а не отдельное окно поверх
 * списка. Прежние диалоги (LoginDialogFragment, CreateUserDialogFragment) и
 * страница с разделами остались в проекте, просто больше не открываются.
 */
public class AuthActivity extends AppCompatActivity {

    private static final String TAG = "AuthActivity";

    private View content, progress;
    private TextView subtitle, switchHint, avatarName, passwordRule, forgotHint;
    private MaterialButton tabSignIn, tabSignUp, submit, avatarButton;
    private TextInputEditText usernameField, passwordField, bioField;
    private TextInputLayout bioLayout;

    private boolean signUpMode = false;
    private boolean sessionChecked = false;
    private Uri avatarUri;
    private ApiService apiService;

    private final ActivityResultLauncher<String> pickAvatar =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri == null) return;
                avatarUri = uri;
                avatarName.setText("Photo selected");
                avatarName.setVisibility(View.VISIBLE);
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_auth);
        apiService = ApiClient.getApiService();

        content = findViewById(R.id.auth_content);
        progress = findViewById(R.id.auth_progress);
        subtitle = findViewById(R.id.auth_subtitle);
        switchHint = findViewById(R.id.auth_switch_hint);
        avatarName = findViewById(R.id.auth_avatar_name);
        tabSignIn = findViewById(R.id.auth_tab_sign_in);
        tabSignUp = findViewById(R.id.auth_tab_sign_up);
        submit = findViewById(R.id.auth_submit);
        avatarButton = findViewById(R.id.auth_avatar_button);
        usernameField = findViewById(R.id.auth_username);
        passwordField = findViewById(R.id.auth_password);
        bioField = findViewById(R.id.auth_bio);
        bioLayout = findViewById(R.id.auth_bio_layout);
        passwordRule = findViewById(R.id.auth_password_rule);
        forgotHint = findViewById(R.id.auth_forgot);

        tabSignIn.setOnClickListener(v -> setMode(false));
        tabSignUp.setOnClickListener(v -> setMode(true));
        switchHint.setOnClickListener(v -> setMode(!signUpMode));
        avatarButton.setOnClickListener(v -> pickAvatar.launch("image/*"));
        forgotHint.setOnClickListener(v -> спроситьКодВосстановления());
        submit.setOnClickListener(v -> {
            if (signUpMode) signUp(); else signIn();
        });

        setMode(false);
        checkSavedSession();
    }

    /**
     * Сохранённая сессия. Токен живёт 30 дней, поэтому обычно человек экрана
     * входа вообще не видит.
     *
     * Токен мог истечь или быть отозванным — проверяем одним запросом о себе.
     * Сеть недоступна — всё равно пускаем внутрь: офлайн-режим и сохранённая
     * переписка должны работать без сервера.
     */
    private void checkSavedSession() {
        int userId = getSharedPreferences("prefs", MODE_PRIVATE).getInt("userId", -1);
        if (userId == -1 || AuthToken.get() == null) {
            String savedName = getSharedPreferences("prefs", MODE_PRIVATE).getString("username", null);
            if (userId != -1 && savedName != null) usernameField.setText(savedName);
            showForm();
            return;
        }

        // Сервер может отвечать долго (на бесплатном хостинге он ещё и
        // просыпается). Ждём недолго и идём внутрь: проверка нужна, чтобы
        // поймать истёкший токен, а не чтобы держать человека на заставке.
        new android.os.Handler(getMainLooper()).postDelayed(() -> {
            if (!sessionChecked) {
                sessionChecked = true;
                openMessenger();
            }
        }, 2500);

        apiService.getUserById(userId).enqueue(new Callback<User>() {
            @Override
            public void onResponse(Call<User> call, Response<User> response) {
                if (sessionChecked) return;
                sessionChecked = true;
                if (response.code() == 401 || response.code() == 403) {
                    sessionExpired();
                } else {
                    openMessenger();
                }
            }

            @Override
            public void onFailure(Call<User> call, Throwable t) {
                if (sessionChecked) return;
                sessionChecked = true;
                Log.w(TAG, "Сессию проверить не удалось, пускаем офлайн: " + t.getMessage());
                openMessenger();
            }
        });
    }

    private void sessionExpired() {
        String savedName = getSharedPreferences("prefs", MODE_PRIVATE).getString("username", null);
        AuthToken.clear(this);
        getSharedPreferences("prefs", MODE_PRIVATE).edit().remove("userId").apply();
        if (savedName != null) usernameField.setText(savedName);
        showForm();
        Toast.makeText(this, "Your session has expired — please sign in again", Toast.LENGTH_LONG).show();
    }

    private void showForm() {
        progress.setVisibility(View.GONE);
        content.setVisibility(View.VISIBLE);
    }

    private void setBusy(boolean busy) {
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
    }

    /** Переключение вкладок: поля «о себе» и фото нужны только при регистрации. */
    private void setMode(boolean signUp) {
        signUpMode = signUp;
        subtitle.setText(signUp ? "Create an account to start chatting" : "Sign in to continue");
        submit.setText(signUp ? "Create account" : "Sign in");
        switchHint.setText(signUp ? "Already have an account? Sign in" : "No account yet? Sign up");
        bioLayout.setVisibility(signUp ? View.VISIBLE : View.GONE);
        passwordRule.setVisibility(signUp ? View.VISIBLE : View.GONE);
        avatarButton.setVisibility(signUp ? View.VISIBLE : View.GONE);
        avatarName.setVisibility(signUp && avatarUri != null ? View.VISIBLE : View.GONE);
        highlightTabs();
    }

    private void highlightTabs() {
        tabSignIn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                android.graphics.Color.parseColor(signUpMode ? "#172033" : "#6366F1")));
        tabSignUp.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                android.graphics.Color.parseColor(signUpMode ? "#6366F1" : "#172033")));
        tabSignIn.setTextColor(android.graphics.Color.parseColor(signUpMode ? "#94A3B8" : "#FFFFFF"));
        tabSignUp.setTextColor(android.graphics.Color.parseColor(signUpMode ? "#FFFFFF" : "#94A3B8"));
    }

    private String text(TextInputEditText field) {
        return field.getText() == null ? "" : field.getText().toString().trim();
    }

    private void signIn() {
        String username = text(usernameField);
        String password = text(passwordField);
        if (username.isEmpty() || password.isEmpty()) {
            Toast.makeText(this, "Enter your username and password", Toast.LENGTH_SHORT).show();
            return;
        }

        setBusy(true);
        apiService.loginUser(new LoginRequest(username, password)).enqueue(new Callback<User>() {
            @Override
            public void onResponse(Call<User> call, Response<User> response) {
                if (response.isSuccessful() && response.body() != null) {
                    completeAuth(response.body());
                } else {
                    setBusy(false);
                    Toast.makeText(AuthActivity.this,
                            response.code() == 401 || response.code() == 404
                                    ? "Wrong username or password"
                                    : "Could not sign in (" + response.code() + ")",
                            Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onFailure(Call<User> call, Throwable t) {
                setBusy(false);
                Toast.makeText(AuthActivity.this, "No connection to the server", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void signUp() {
        String username = text(usernameField);
        String password = text(passwordField);
        String bio = text(bioField);
        if (username.isEmpty() || password.isEmpty()) {
            Toast.makeText(this, "Username and password are required", Toast.LENGTH_SHORT).show();
            return;
        }
        // То же правило, что на сервере: прежде человек узнавал о нём отказом
        // уже после нажатия «Create account».
        if (!парольГоден(password)) {
            Toast.makeText(this, "Password must be at least 9 characters long, contain letters and numbers",
                    Toast.LENGTH_LONG).show();
            return;
        }

        RequestBody usernameBody = RequestBody.create(MediaType.parse("text/plain"), username);
        RequestBody passwordBody = RequestBody.create(MediaType.parse("text/plain"), password);
        RequestBody bioBody = bio.isEmpty() ? null : RequestBody.create(MediaType.parse("text/plain"), bio);

        MultipartBody.Part avatarPart = null;
        if (avatarUri != null) {
            try {
                avatarPart = readAvatar(avatarUri);
            } catch (IOException e) {
                Toast.makeText(this, "Could not read the photo", Toast.LENGTH_SHORT).show();
                return;
            }
        }

        setBusy(true);
        apiService.createUser(usernameBody, passwordBody, bioBody, avatarPart).enqueue(new Callback<User>() {
            @Override
            public void onResponse(Call<User> call, Response<User> response) {
                if (response.isSuccessful() && response.body() != null) {
                    User создан = response.body();
                    if (создан.getRecoveryCode() != null) {
                        setBusy(false);
                        показатьКод(создан.getRecoveryCode(), () -> completeAuth(создан));
                    } else {
                        completeAuth(создан);
                    }
                } else {
                    setBusy(false);
                    Toast.makeText(AuthActivity.this,
                            response.code() == 409
                                    ? "That username is already taken"
                                    : "Could not create the account (" + response.code() + ")",
                            Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onFailure(Call<User> call, Throwable t) {
                setBusy(false);
                Toast.makeText(AuthActivity.this, "No connection to the server", Toast.LENGTH_SHORT).show();
            }
        });
    }

    /**
     * Читаем картинку целиком через ContentResolver.
     *
     * InputStream.available() у некоторых провайдеров возвращает не весь размер,
     * поэтому копируем до конца потока, иначе аватар уходил бы обрезанным.
     */
    private MultipartBody.Part readAvatar(Uri uri) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Поток недоступен");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            RequestBody body = RequestBody.create(MediaType.parse("image/*"), out.toByteArray());
            return MultipartBody.Part.createFormData("avatar", "avatar.jpg", body);
        }
    }

    /** Вход удался: сохраняем сессию, готовим ключи, поднимаем соединение. */
    private void completeAuth(User user) {
        if (user.getToken() != null) AuthToken.set(this, user.getToken());

        SharedPreferences.Editor prefs = getSharedPreferences("prefs", MODE_PRIVATE).edit();
        prefs.putInt("userId", user.getId());
        prefs.putString("username", user.getUsername());
        prefs.apply();

        // Приложение держит текущего пользователя у себя и по этому вызову
        // регистрирует устройство для push: иначе уведомления заработали бы
        // только после перезапуска.
        if (getApplication() instanceof App) {
            App app = (App) getApplication();
            app.setCurrentUserId(user.getId()); // внутри регистрирует устройство для push
            app.setCurrentUsername(user.getUsername());
        } else {
            PushMessagingService.registerCurrentToken(this);
        }

        AuthKeys.ensure(this, user.getId());

        startCallService("UPDATE_USER");
        startCallService("LOGIN_USER");

        openMessenger();
    }

    /** Сообщить сервису соединения о новом пользователе. minSdk 24 — отсюда проверка. */
    private void startCallService(String action) {
        Intent intent = new Intent(this, CallService.class);
        intent.putExtra("action", action);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
    }

    // ---------- восстановление пароля по коду ----------

    /** То же правило, что на сервере (UserService.isValidPassword). */
    private boolean парольГоден(String значение) {
        return значение != null && значение.length() >= 9
                && значение.matches(".*[a-zA-Z].*") && значение.matches(".*\\d.*");
    }

    /**
     * Показать код восстановления — один раз, сразу после регистрации.
     *
     * Почты и телефона у учётной записи нет, и это единственный путь назад,
     * если пароль забудется. Поэтому внутрь пускаем только после того, как
     * человек подтвердит, что код записал.
     */
    private void показатьКод(String код, Runnable дальше) {
        показатьКод("Save your recovery code",
                "This is the only way back into your account if you forget the password: "
                        + "there is no email or phone number here. The code is shown once.",
                код, дальше);
    }

    private void показатьКод(String заголовок, String пояснениеТекст, String код, Runnable дальше) {
        android.widget.LinearLayout столбик = new android.widget.LinearLayout(this);
        столбик.setOrientation(android.widget.LinearLayout.VERTICAL);
        int отступ = (int) (20 * getResources().getDisplayMetrics().density);
        столбик.setPadding(отступ, отступ, отступ, 0);

        TextView пояснение = new TextView(this);
        пояснение.setText(пояснениеТекст);
        пояснение.setTextSize(13.5f);
        пояснение.setTextColor(android.graphics.Color.parseColor("#94A3B8"));
        столбик.addView(пояснение);

        TextView самКод = new TextView(this);
        самКод.setText(код);
        самКод.setTextSize(20f);
        самКод.setTypeface(android.graphics.Typeface.MONOSPACE);
        самКод.setTextColor(android.graphics.Color.parseColor("#E2E8F0"));
        самКод.setGravity(android.view.Gravity.CENTER);
        самКод.setPadding(0, отступ, 0, 0);
        самКод.setTextIsSelectable(true);
        столбик.addView(самКод);

        androidx.appcompat.app.AlertDialog окно = new com.google.android.material.dialog
                .MaterialAlertDialogBuilder(this, R.style.AlertDialog_UP12)
                .setTitle(заголовок)
                .setView(столбик)
                .setCancelable(false)
                .setPositiveButton("I saved it", (д, к) -> дальше.run())
                .setNeutralButton("Copy", null) // слушатель ставим ниже, иначе окно закроется
                .show();

        // «Copy» не должна закрывать окно: иначе человек копирует и
        // проваливается внутрь, не успев прочитать предупреждение.
        окно.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            android.content.ClipboardManager буфер =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (буфер != null) {
                буфер.setPrimaryClip(android.content.ClipData.newPlainText("UP12 recovery code", код));
                Toast.makeText(this, "Code copied", Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** Окно смены пароля по коду: имя, код, новый пароль. */
    private void спроситьКодВосстановления() {
        android.widget.LinearLayout столбик = new android.widget.LinearLayout(this);
        столбик.setOrientation(android.widget.LinearLayout.VERTICAL);
        int отступ = (int) (20 * getResources().getDisplayMetrics().density);
        столбик.setPadding(отступ, отступ, отступ, 0);

        android.widget.EditText имя = полеОкна("Username");
        имя.setText(text(usernameField));
        столбик.addView(имя);

        android.widget.EditText код = полеОкна("Recovery code");
        код.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        столбик.addView(код);

        // Подсказка стоит сразу под своим полем, а не общим списком внизу:
        // иначе читаешь её, уже забыв, к чему она относится.
        столбик.addView(подписьОкна("The code you saved when you signed up, like "
                + "ABCD-EFGH-JKLM-NPQR. Lost it? Ask from a device where you are still "
                + "signed in: Settings \u2192 Recovery code."));

        android.widget.EditText новый = полеОкна("New password");
        новый.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        столбик.addView(новый);

        столбик.addView(подписьОкна("At least 9 characters, with letters and digits."));

        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.AlertDialog_UP12)
                .setTitle("Recover your password")
                .setView(столбик)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Change the password", (д, к) -> восстановить(
                        имя.getText().toString().trim(),
                        код.getText().toString().trim().toUpperCase(),
                        новый.getText().toString()))
                .show();
    }

    /** Поле ввода для окна: цвета задаём сами — окно тёмное. */
    private android.widget.EditText полеОкна(String подсказка) {
        android.widget.EditText поле = new android.widget.EditText(this);
        поле.setHint(подсказка);
        поле.setTextColor(android.graphics.Color.parseColor("#E2E8F0"));
        поле.setHintTextColor(android.graphics.Color.parseColor("#64748B"));
        поле.setTextSize(15f);
        android.widget.LinearLayout.LayoutParams мера = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        мера.bottomMargin = (int) (6 * getResources().getDisplayMetrics().density);
        поле.setLayoutParams(мера);
        return поле;
    }

    /** Пояснение под полем. */
    private TextView подписьОкна(String текст) {
        TextView подпись = new TextView(this);
        подпись.setText(текст);
        подпись.setTextSize(12.5f);
        подпись.setTextColor(android.graphics.Color.parseColor("#94A3B8"));
        подпись.setLineSpacing(0f, 1.15f);
        int низ = (int) (14 * getResources().getDisplayMetrics().density);
        подпись.setPadding(0, 0, 0, низ);
        return подпись;
    }

    private void восстановить(String имя, String код, String новыйПароль) {
        if (имя.isEmpty() || код.isEmpty()) {
            Toast.makeText(this, "Enter your username and recovery code", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!парольГоден(новыйПароль)) {
            Toast.makeText(this, "Password must be at least 9 characters long, contain letters and numbers",
                    Toast.LENGTH_LONG).show();
            return;
        }
        java.util.Map<String, String> тело = new java.util.HashMap<>();
        тело.put("username", имя);
        тело.put("code", код);
        тело.put("newPassword", новыйПароль);

        setBusy(true);
        apiService.recoverPassword(тело).enqueue(new Callback<java.util.Map<String, String>>() {
            @Override
            public void onResponse(Call<java.util.Map<String, String>> call,
                                   Response<java.util.Map<String, String>> response) {
                setBusy(false);
                if (response.isSuccessful()) {
                    usernameField.setText(имя);
                    passwordField.setText("");
                    String следующий = response.body() == null ? null : response.body().get("recoveryCode");
                    if (следующий != null) {
                        // Применённый код погашен, сервер выдал взамен новый:
                        // показываем сразу, иначе человек уйдёт обрадованный и
                        // снова останется без запасного ключа.
                        показатьКод("Password changed",
                                "The code you just used no longer works. Here is the next one \u2014 "
                                        + "save it the same way. It is shown once.",
                                следующий,
                                () -> Toast.makeText(AuthActivity.this,
                                        "Now sign in with the new password", Toast.LENGTH_LONG).show());
                    } else {
                        Toast.makeText(AuthActivity.this,
                                "Password changed \u2014 sign in with the new one", Toast.LENGTH_LONG).show();
                    }
                } else {
                    Toast.makeText(AuthActivity.this,
                            "Wrong username or recovery code", Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onFailure(Call<java.util.Map<String, String>> call, Throwable t) {
                setBusy(false);
                Toast.makeText(AuthActivity.this, "No connection to the server", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void openMessenger() {
        Intent intent = new Intent(this, MessengerMainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(intent);
        finish();
    }
}
