import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { extractApiError } from '../../../lib/apiErrors';
import { useAuthStore } from '../../../stores/authStore';
import { loginWithGoogle } from '../api/authApi';
import { AuthCard } from '../components/AuthCard';

/**
 * Supabase redirects here after Google OAuth with the Supabase access token
 * in the URL fragment (#access_token=...). We exchange it at the backend for
 * a Trigrid JWT (POST /api/auth/google) and scrub the fragment from history.
 */
export function GoogleCallbackPage() {
  const navigate = useNavigate();
  const setSession = useAuthStore((state) => state.setSession);
  const [error, setError] = useState<string | null>(null);
  const startedRef = useRef(false);

  useEffect(() => {
    if (startedRef.current) return;
    startedRef.current = true;

    const params = new URLSearchParams(window.location.hash.replace(/^#/, ''));
    const accessToken = params.get('access_token');
    const oauthError = params.get('error_description') ?? params.get('error');
    // Scrub tokens from the address bar / history immediately.
    window.history.replaceState(null, '', window.location.pathname);

    if (oauthError) {
      setError(`Google sign-in was not completed: ${oauthError}`);
      return;
    }
    if (!accessToken) {
      setError('Google sign-in did not return an access token. Please try again.');
      return;
    }

    loginWithGoogle(accessToken)
      .then((result) => {
        // The user may have left via "Back to sign in" while the exchange was
        // in flight; don't yank them to the dashboard from wherever they are.
        // (An effect-cleanup flag is not usable here: StrictMode remounts
        // would cancel the one exchange startedRef allows.)
        if (window.location.pathname !== '/auth/callback') {
          return;
        }
        setSession(result.accessToken, result.user);
        navigate('/dashboard', { replace: true });
      })
      .catch((requestError: unknown) => {
        if (window.location.pathname === '/auth/callback') {
          setError(extractApiError(requestError).message);
        }
      });
  }, [navigate, setSession]);

  return (
    <AuthCard
      title="Signing you in…"
      subtitle="Completing Google sign-in."
      footer={
        <p className="text-slate-400">
          <Link to="/login" className="font-medium text-cyan-400 hover:text-cyan-300">
            Back to sign in
          </Link>
        </p>
      }
    >
      {error !== null ? (
        <Alert tone="error">{error}</Alert>
      ) : (
        <p className="text-sm text-slate-400">Please wait while we complete your sign-in.</p>
      )}
    </AuthCard>
  );
}
