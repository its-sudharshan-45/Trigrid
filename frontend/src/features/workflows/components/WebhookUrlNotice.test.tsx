import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { WebhookUrlNotice } from './WebhookUrlNotice';

const WEBHOOK_URL = 'https://api.trigrid.test/api/webhooks/wh_123';
const COPY_FAILURE_MESSAGE =
  'Could not copy automatically. Select the URL and copy it manually.';

const originalClipboardDescriptor = Object.getOwnPropertyDescriptor(navigator, 'clipboard');

function stubClipboard(value: unknown) {
  Object.defineProperty(navigator, 'clipboard', {
    configurable: true,
    value,
  });
}

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  if (originalClipboardDescriptor === undefined) {
    Reflect.deleteProperty(navigator, 'clipboard');
  } else {
    Object.defineProperty(navigator, 'clipboard', originalClipboardDescriptor);
  }
});

describe('WebhookUrlNotice', () => {
  it('shows the one-time URL and copy guidance', () => {
    render(<WebhookUrlNotice url={WEBHOOK_URL} />);

    expect(screen.getByText(/shown only once/i)).toBeInTheDocument();
    expect(screen.getByText(WEBHOOK_URL)).toBeInTheDocument();
    expect(
      screen.getByText(/token cannot be displayed again after you leave this page/i),
    ).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Copy webhook URL' })).toBeInTheDocument();
  });

  it('copies the URL and shows success feedback', async () => {
    const writeText = vi.fn((_text: string) => Promise.resolve());
    stubClipboard({ writeText });

    render(<WebhookUrlNotice url={WEBHOOK_URL} />);
    fireEvent.click(screen.getByRole('button', { name: 'Copy webhook URL' }));

    await waitFor(() => {
      expect(writeText).toHaveBeenCalledWith(WEBHOOK_URL);
    });
    expect(await screen.findByText('Copied to clipboard.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Copied' })).toBeInTheDocument();
  });

  it('resets the success feedback after a short delay', async () => {
    vi.useFakeTimers();
    const writeText = vi.fn((_text: string) => Promise.resolve());
    stubClipboard({ writeText });

    render(<WebhookUrlNotice url={WEBHOOK_URL} />);
    fireEvent.click(screen.getByRole('button', { name: 'Copy webhook URL' }));
    await act(async () => {
      await Promise.resolve();
      await Promise.resolve();
    });

    expect(screen.getByText('Copied to clipboard.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Copied' })).toBeInTheDocument();

    act(() => {
      vi.advanceTimersByTime(2500);
    });

    expect(screen.queryByText('Copied to clipboard.')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Copy webhook URL' })).toBeInTheDocument();
  });

  it('explains how to copy manually when the clipboard API is unavailable', async () => {
    stubClipboard(undefined);

    render(<WebhookUrlNotice url={WEBHOOK_URL} />);
    fireEvent.click(screen.getByRole('button', { name: 'Copy webhook URL' }));

    expect(await screen.findByText(COPY_FAILURE_MESSAGE)).toBeInTheDocument();
    expect(screen.queryByText('Copied to clipboard.')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Copy webhook URL' })).toBeInTheDocument();
  });

  it('shows failure feedback when writing to the clipboard fails', async () => {
    const writeText = vi.fn((_text: string) => Promise.reject(new Error('Clipboard denied')));
    stubClipboard({ writeText });

    render(<WebhookUrlNotice url={WEBHOOK_URL} />);
    fireEvent.click(screen.getByRole('button', { name: 'Copy webhook URL' }));

    expect(await screen.findByText(COPY_FAILURE_MESSAGE)).toBeInTheDocument();
    expect(screen.queryByText('Copied to clipboard.')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Copy webhook URL' })).toBeInTheDocument();
  });
});
