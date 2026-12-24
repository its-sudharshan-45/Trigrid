import { useEffect, useRef, useState } from 'react';
import { Button } from '../../../components/ui/Button';

const COPY_FEEDBACK_MS = 2500;

type CopyStatus = 'idle' | 'copied' | 'failed';

type WebhookUrlNoticeProps = {
  url: string;
};

export function WebhookUrlNotice({ url }: WebhookUrlNoticeProps) {
  const [copyStatus, setCopyStatus] = useState<CopyStatus>('idle');
  const resetTimer = useRef<number | null>(null);

  useEffect(() => {
    return () => {
      if (resetTimer.current !== null) {
        window.clearTimeout(resetTimer.current);
      }
    };
  }, []);

  function clearResetTimer() {
    if (resetTimer.current !== null) {
      window.clearTimeout(resetTimer.current);
      resetTimer.current = null;
    }
  }

  async function handleCopy() {
    clearResetTimer();
    try {
      const clipboard: Clipboard | undefined = navigator.clipboard;
      if (clipboard === undefined) {
        setCopyStatus('failed');
        return;
      }
      await clipboard.writeText(url);
      setCopyStatus('copied');
      resetTimer.current = window.setTimeout(() => {
        resetTimer.current = null;
        setCopyStatus('idle');
      }, COPY_FEEDBACK_MS);
    } catch {
      setCopyStatus('failed');
    }
  }

  const copied = copyStatus === 'copied';
  const failed = copyStatus === 'failed';

  return (
    <div className="mt-2 space-y-1.5">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="text-xs font-semibold uppercase tracking-wide">
          Webhook URL — shown only once
        </p>
        <Button variant="secondary" size="sm" onClick={handleCopy}>
          {copied ? 'Copied' : 'Copy webhook URL'}
        </Button>
      </div>
      <code className="block break-all rounded-lg border border-emerald-500/30 bg-slate-950/60 px-3 py-2 font-mono text-xs text-emerald-100">
        {url}
      </code>
      <p className="text-xs">
        Copy this URL now. The token cannot be displayed again after you leave this page.
      </p>
      <p
        aria-live="polite"
        className={`min-h-[1rem] text-xs font-medium ${failed ? 'text-rose-200' : 'text-emerald-100'}`}
      >
        {copied ? 'Copied to clipboard.' : null}
        {failed ? 'Could not copy automatically. Select the URL and copy it manually.' : null}
      </p>
    </div>
  );
}
