import React, { useCallback, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { toast } from 'react-toastify';
import { loginUser } from '../api/messages';
import { setAuthToken } from '../authToken';
import { generateAndSaveKeys } from '../api/keys';
import { useUserStatusContext } from '../context/UserStatusContext';
import { useCallWebSocket } from '../context/CallWebSocketContext';
import { usePrivateMessageNotification } from '../context/PrivateMessageNotificationContext';
import { enableWebPush } from '../webPush';
import '../styles/Auth.css';

/**
 * Вход, регистрация и восстановление пароля — отдельный экран.
 *
 * Раньше поля логина и кнопка создания пользователя висели в шапке списка
 * чатов и были видны даже тому, кто уже вошёл. Теперь как в любом мессенджере:
 * без аккаунта виден только этот экран, а вошедший его не видит вовсе —
 * сессия живёт 30 дней.
 *
 * Восстановление идёт по коду, а не по почте: почты у учётной записи нет.
 * Код выдаётся один раз при регистрации, человек хранит его у себя; на
 * сервере лежит только отпечаток.
 */
const Auth = () => {
  // Телефон или большой экран — тот же порог, что и в стилях.
  const широкийЭкран = typeof window !== 'undefined'
    && window.matchMedia('(min-width: 801px)').matches;
  const navigate = useNavigate();
  const location = useLocation();
  const { initializeWebSocket, sendOnlineStatus } = useUserStatusContext();
  const { setCurrentUserId: setCallUserId } = useCallWebSocket();
  const { setCurrentUserId: setNotificationUserId } = usePrivateMessageNotification();

  // 'in' — вход, 'up' — регистрация, 'recover' — восстановление пароля
  const [режим, setРежим] = useState('in');
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [bio, setBio] = useState('');
  const [avatar, setAvatar] = useState(null);
  const [busy, setBusy] = useState(false);
  const [код, setКод] = useState('');
  /* Новорождённая учётная запись и её код: показываем код и ждём, пока
     человек его сохранит, и только потом пускаем внутрь. */
  const [новичок, setНовичок] = useState(null);
  /* Код, выданный взамен потраченного при восстановлении. */
  const [следующийКод, setСледующийКод] = useState(null);

  const signUpMode = режим === 'up';
  const recoverMode = режим === 'recover';

  /** Куда человек шёл до того, как его остановил вход. */
  const destination = (location.state && location.state.from) || '/';

  const completeAuth = useCallback(async (user) => {
    const userId = Number(user.id);
    localStorage.setItem('userId', String(userId));
    localStorage.setItem('username', user.username);
    if (user.avatar) localStorage.setItem('userAvatar', user.avatar);
    else localStorage.removeItem('userAvatar');

    setCallUserId(userId);
    setNotificationUserId(userId);
    await generateAndSaveKeys(userId);
    initializeWebSocket(userId, user.username);
    sendOnlineStatus();
    // Уведомления при закрытой вкладке: если разрешение уже дано, токен
    // уйдёт на сервер сразу; если нет — спросим при первом действии (см.
    // UserInteractionContext) и подпишемся тогда
    enableWebPush(userId);
    navigate(destination, { replace: true });
  }, [destination, initializeWebSocket, navigate, sendOnlineStatus, setCallUserId, setNotificationUserId]);

  const signIn = async () => {
    if (!username.trim() || !password) {
      toast.error('Enter your username and password');
      return;
    }
    setBusy(true);
    try {
      const user = await loginUser({ username: username.trim(), password });
      await completeAuth(user);
      toast.success('Welcome back!');
    } catch (error) {
      toast.error(error.message || 'Wrong username or password');
    } finally {
      setBusy(false);
    }
  };

  /** То же правило, что на сервере (UserService.isValidPassword). */
  const парольГоден = (значение) =>
    значение.length >= 9 && /[a-zA-Z]/.test(значение) && /\d/.test(значение);

  /**
   * Регистрация отправляется формой, а не JSON: вместе с именем и паролем
   * может приехать фотография.
   */
  const signUp = async () => {
    if (!username.trim() || !password) {
      toast.error('Username and password are required');
      return;
    }
    // Проверяем здесь же: прежде человек узнавал правило только отказом
    // сервера, уже нажав «Create account».
    if (!парольГоден(password)) {
      toast.error('Password must be at least 9 characters long, contain letters and numbers');
      return;
    }
    setBusy(true);
    try {
      const form = new FormData();
      form.append('username', username.trim());
      form.append('password', password);
      form.append('bio', bio);
      if (avatar) form.append('avatar', avatar);

      const response = await fetch('https://unlimitedpossibilities12.org/api/users/create', {
        method: 'POST',
        body: form,
      });
      if (!response.ok) throw new Error(await response.text());

      const user = await response.json();
      if (user.token) setAuthToken(user.token);
      if (user.recoveryCode) {
        // Код показываем один раз: внутрь пустим, когда человек подтвердит,
        // что записал его. Второго случая увидеть этот код не будет.
        setНовичок(user);
      } else {
        await completeAuth(user);
        toast.success('Your account is ready');
      }
    } catch (error) {
      toast.error(error.message || 'Could not create the account');
    } finally {
      setBusy(false);
    }
  };

  /** Смена пароля по коду восстановления. */
  const recover = async () => {
    if (!username.trim() || !код.trim()) {
      toast.error('Enter your username and recovery code');
      return;
    }
    if (!парольГоден(password)) {
      toast.error('Password must be at least 9 characters long, contain letters and numbers');
      return;
    }
    setBusy(true);
    try {
      const response = await fetch('https://unlimitedpossibilities12.org/api/users/recover', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          username: username.trim(),
          code: код.trim().toUpperCase(),
          newPassword: password,
        }),
      });
      const ответ = await response.json().catch(() => ({}));
      if (!response.ok) throw new Error(ответ.error || 'Could not change the password');

      setРежим('in');
      setPassword('');
      setКод('');
      // Применённый код погашен, сервер выдал взамен новый — показываем сразу,
      // иначе человек уйдёт обрадованный и снова останется без запасного ключа.
      if (ответ.recoveryCode) setСледующийКод(ответ.recoveryCode);
      else toast.success('Password changed — sign in with the new one');
    } catch (error) {
      toast.error(error.message);
    } finally {
      setBusy(false);
    }
  };

  const submit = (event) => {
    event.preventDefault();
    if (recoverMode) recover();
    else if (signUpMode) signUp();
    else signIn();
  };

  const скопироватьКод = async (значение) => {
    try {
      await navigator.clipboard.writeText(значение);
      toast.success('Code copied');
    } catch {
      toast.info('Select the code and copy it by hand');
    }
  };

  /* Пароль сменён: прежний код потрачен, показываем новый. */
  if (следующийКод) {
    return (
      <div className="auth-wrap">
        <div className="auth-card">
          <h2 className="auth-title">Password changed</h2>
          <p className="auth-note">
            The code you just used no longer works. Here is the next one — save it
            the same way. It is shown once.
          </p>

          <div className="auth-code">{следующийКод}</div>

          <button type="button" className="auth-tab" onClick={() => скопироватьКод(следующийКод)}>
            Copy the code
          </button>

          <button
            type="button"
            className="auth-submit"
            onClick={() => {
              setСледующийКод(null);
              toast.success('Now sign in with the new password');
            }}
          >
            I saved it — sign in
          </button>
        </div>
      </div>
    );
  }

  /* Экран с кодом восстановления — вместо формы, сразу после регистрации. */
  if (новичок) {
    return (
      <div className="auth-wrap">
        <div className="auth-card">
          <h2 className="auth-title">Save your recovery code</h2>
          <p className="auth-note">
            This is the only way back into your account if you forget the password:
            there is no email or phone number here. The code is shown once.
          </p>

          <div className="auth-code">{новичок.recoveryCode}</div>

          <button type="button" className="auth-tab" onClick={() => скопироватьКод(новичок.recoveryCode)}>
            Copy the code
          </button>

          <button
            type="button"
            className="auth-submit"
            onClick={async () => {
              const человек = новичок;
              setНовичок(null);
              await completeAuth(человек);
              toast.success('Your account is ready');
            }}
          >
            I saved it — continue
          </button>
        </div>
      </div>
    );
  }

  return (
    <div className="auth-wrap">
      <form className="auth-card" onSubmit={submit}>
        {/* Названия продукта здесь нет: оно и так стоит над окном, в шапке.
            На карточке пишем, что человек сейчас делает. */}
        <h2 className="auth-title">
          {recoverMode ? 'Recover your password' : signUpMode ? 'Create an account' : 'Sign in to continue'}
        </h2>

        {!recoverMode && (
          <div className="auth-tabs">
            <button
              type="button"
              className={`auth-tab ${signUpMode ? '' : 'auth-tab-active'}`}
              onClick={() => setРежим('in')}
            >
              Sign in
            </button>
            <button
              type="button"
              className={`auth-tab ${signUpMode ? 'auth-tab-active' : ''}`}
              onClick={() => setРежим('up')}
            >
              Sign up
            </button>
          </div>
        )}

        {/* На телефоне курсор в поле сразу поднимает клавиатуру, а она
            закрывает полэкрана: человек видит обрезанную карточку, не успев
            понять, куда попал. На большом экране это удобно и остаётся. */}
        <input
          type="text"
          className="auth-input"
          placeholder="Username"
          autoFocus={широкийЭкран}
          autoComplete="username"
          value={username}
          onChange={(e) => setUsername(e.target.value)}
        />

        {recoverMode && (
          <>
            <input
              type="text"
              className="auth-input auth-code-input"
              placeholder="Recovery code"
              autoComplete="one-time-code"
              value={код}
              onChange={(e) => setКод(e.target.value)}
            />
            <p className="auth-hint">
              The code you saved when you signed up, like ABCD-EFGH-JKLM-NPQR.
              Lost it too? Ask from a device where you are still signed in:
              Settings → Recovery code.
            </p>
          </>
        )}

        <div className="auth-password">
          <input
            type={showPassword ? 'text' : 'password'}
            className="auth-input"
            placeholder={recoverMode ? 'New password' : 'Password'}
            autoComplete={signUpMode || recoverMode ? 'new-password' : 'current-password'}
            value={password}
            onChange={(e) => setPassword(e.target.value)}
          />
          <button
            type="button"
            className="auth-password-toggle"
            onClick={() => setShowPassword((shown) => !shown)}
            title={showPassword ? 'Hide password' : 'Show password'}
          >
            {showPassword ? '🙈' : '👁'}
          </button>
        </div>

        {(signUpMode || recoverMode) && (
          <p className="auth-hint">At least 9 characters, with letters and digits</p>
        )}

        {signUpMode && (
          <>
            <textarea
              className="auth-input auth-textarea"
              placeholder="About me (optional)"
              rows={3}
              maxLength={244}
              value={bio}
              onChange={(e) => setBio(e.target.value)}
            />
            <label className="auth-file">
              <input type="file" accept="image/*" onChange={(e) => setAvatar(e.target.files[0])} />
              <span>{avatar ? avatar.name : 'Choose a photo (optional)'}</span>
            </label>
          </>
        )}

        <button type="submit" className="auth-submit" disabled={busy}>
          {busy
            ? 'Please wait…'
            : recoverMode
              ? 'Change the password'
              : signUpMode
                ? 'Create account'
                : 'Sign in'}
        </button>

        {!recoverMode && (
          <button type="button" className="auth-switch" onClick={() => setРежим('recover')}>
            Forgot your password?
          </button>
        )}

        <button
          type="button"
          className="auth-switch"
          onClick={() => setРежим(recoverMode ? 'in' : signUpMode ? 'in' : 'up')}
        >
          {recoverMode
            ? 'Back to sign in'
            : signUpMode
              ? 'Already have an account? Sign in'
              : 'No account yet? Sign up'}
        </button>
      </form>
    </div>
  );
};

export default Auth;
