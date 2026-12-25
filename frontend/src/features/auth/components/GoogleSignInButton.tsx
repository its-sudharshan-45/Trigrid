import { useEffect, useState } from 'react';
import { getGoogleConfig } from '../api/authApi';
import type { GoogleConfig } from '../api/authApi';

function GoogleIcon() {
  return (
    <svg width="18" height="18" viewBox="0 0 48 48" aria-hidden="true">
      <path fill="#FFC107" d="M43.6 20.1H42V20H24v8h11.3C33.7 32.7 29.2 36 24 36c-6.6 0-12-5.4-12-12s5.4-12 12-12c3.1 0 5.8 1.1 8 3l5.7-5.7C34.3 8.2 29.4 6 24 6 13 6 4 15 4 24s9 18 20 18 18-9 18-18c0-1.3-.2-2.6-.4-3.9z" />
      <path fill="#FF3D00" d="M6.3 14.7l6.6 4.8C14.7 15.1 19 12 24 12c3.1 0 5.8 1.1 8 3l5.7-5.7C34.3 8.2 29.4 6 24 6 16.1 6 9.3 9.6 6.3 14.7z" />
      <path fill="#4CAF50" d="M24 42c5.2 0 9.9-2 13.4-5.2l-6.2-5.2C29.2 33.1 26.7 34 24 34c-5.2 0-9.6-3.3-11.3-8l-6.5 5C9.5 39.6 16.2 42 24 42z" />
      <path fill="#1976D2" d="M43.6 20.1H42V20H24v8h11.3c-.8 2.3-2.3 4.3-4.1 5.6l6.2 5.2C36.9 39.4 42 34.1 42 24c0-1.3-.2-2.6-.4-3.9z" />
    </svg>
  );
}

/**
 * Renders only when the backend reports Google sign-in enabled
 * (SUPABASE_ANON_KEY configured). Clicking redirects to Supabase OAuth;
 * Supabase returns to /auth/callback with the access token in the fragment.
 */
export function GoogleSignInButton() {
  const [config, setConfig] = useState<GoogleConfig | null>(null);

  useEffect(() => {
    let active = true;
    try {
      getGoogleConfig()
        .then((cfg) => {
          if (active) setConfig(cfg);
        })
        .catch(() => {
          if (active) setConfig(null);
        });
    } catch {
      setConfig(null);
    }
    return () => {
      active = false;
    };
  }, []);

  if (!config?.enabled || !config.supabaseUrl) {
    return null;
  }

  function handleClick() {
    const redirectTo = `${window.location.origin}/auth/callback`;
    const url = `${config!.supabaseUrl!.replace(/\/$/, '')}/auth/v1/authorize?provider=google&redirect_to=${encodeURIComponent(redirectTo)}`;
    window.location.href = url;
  }

  return (
    <div className="space-y-4">
      <button
        type="button"
        onClick={handleClick}
        className="inline-flex w-full items-center justify-center gap-3 rounded-lg bg-white px-4 py-2.5 text-sm font-semibold text-slate-900 transition hover:bg-slate-100 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-cyan-300"
      >
        <GoogleIcon />
        Continue with Google
      </button>
      <div className="flex items-center gap-3 text-xs text-slate-500" aria-hidden="true">
        <span className="h-px flex-1 bg-slate-800" />
        or continue with email
        <span className="h-px flex-1 bg-slate-800" />
      </div>
    </div>
  );
}
