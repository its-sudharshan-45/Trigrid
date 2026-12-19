import { cleanup, fireEvent, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { useAuthStore } from './stores/authStore';
import { authenticate, currentPath, renderAppAt, resetAuthState } from './test/testUtils';

describe('App routing and authentication shell', () => {
  beforeEach(() => {
    resetAuthState();
  });

  afterEach(() => {
    cleanup();
    resetAuthState();
  });

  it('redirects unauthenticated visitors from the root to the login page', async () => {
    renderAppAt('/');

    expect(await screen.findByRole('heading', { name: 'Sign in to Trigrid' })).toBeInTheDocument();
    expect(currentPath()).toBe('/login');
  });

  it('protects dashboard and settings routes and returns to login', async () => {
    renderAppAt('/dashboard');
    expect(await screen.findByRole('heading', { name: 'Sign in to Trigrid' })).toBeInTheDocument();
    expect(currentPath()).toBe('/login');
    expect(screen.queryByRole('heading', { name: 'Dashboard' })).not.toBeInTheDocument();

    cleanup();
    resetAuthState();
    renderAppAt('/settings?section=security');
    expect(await screen.findByRole('heading', { name: 'Sign in to Trigrid' })).toBeInTheDocument();
    expect(currentPath()).toBe('/login');
    expect(screen.queryByRole('heading', { name: 'Settings' })).not.toBeInTheDocument();
  });

  it('shows the dashboard placeholder cards for an authenticated user', async () => {
    authenticate();
    renderAppAt('/');

    expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
    expect(currentPath()).toBe('/dashboard');
    expect(screen.getByRole('heading', { name: 'Workspace snapshot' })).toBeInTheDocument();
    expect(screen.getByText('Placeholder data')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Workflows' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Active workflows' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Executions' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Success rate' })).toBeInTheDocument();
    expect(screen.getByText('Welcome, Asha. Your authenticated workspace is ready.')).toBeInTheDocument();
    expect(screen.getByText('asha@example.com')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Sign in to Trigrid' })).not.toBeInTheDocument();
  });

  it('keeps authenticated users out of public auth pages', async () => {
    authenticate();
    renderAppAt('/login');

    expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
    expect(currentPath()).toBe('/dashboard');

    cleanup();
    resetAuthState();
    authenticate();
    renderAppAt('/register');
    expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
    expect(currentPath()).toBe('/dashboard');
  });

  it('redirects unknown paths to the appropriate landing page', async () => {
    renderAppAt('/does-not-exist');
    expect(await screen.findByRole('heading', { name: 'Sign in to Trigrid' })).toBeInTheDocument();
    expect(currentPath()).toBe('/login');

    cleanup();
    resetAuthState();
    authenticate();
    renderAppAt('/does-not-exist');
    expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
    expect(currentPath()).toBe('/dashboard');
  });

  it('logs out by clearing the in-memory session and returning to login', async () => {
    authenticate();
    renderAppAt('/dashboard');
    expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Log out' }));

    expect(await screen.findByRole('heading', { name: 'Sign in to Trigrid' })).toBeInTheDocument();
    expect(currentPath()).toBe('/login');
    expect(useAuthStore.getState().accessToken).toBeNull();
    expect(useAuthStore.getState().user).toBeNull();
    expect(localStorage.length).toBe(0);
    expect(sessionStorage.length).toBe(0);
    expect(document.cookie).not.toContain('test-access-token');
  });
});
