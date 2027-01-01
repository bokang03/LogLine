// 요청 오류를 화면에 보여준다(설계 4.6의 표). 서버가 준 HTML은 쓰지 않는다.
import { useEffect, useState } from 'react';
import type { ApiError } from '../api/request';

export function errorMessage(error: ApiError): string {
  if (error.kind !== 'api') {
    return '서버에 연결하지 못했어요.';
  }
  if (error.status === 404) {
    return '없거나 볼 수 없는 내용이에요.';
  }
  if (error.status === 413) {
    return '내용이 너무 커요.';
  }
  return error.message;
}

/** 같은 요청을 다시 보내면 나아질 수 있는 오류 */
export function canRetry(error: ApiError): boolean {
  if (error.kind === 'blocked') {
    return false;
  }
  return error.kind !== 'api' || error.status === 429 || (error.status ?? 0) >= 500;
}

export function ErrorNotice({ error, onRetry }: { error: ApiError; onRetry?: () => void }) {
  const wait = useCountdown(error.status === 429 ? (error.retryAfterSeconds ?? 0) : 0, error);
  // 계정이 바뀐 안내는 화면 위에 한 번만 보여준다(Frame).
  if (error.kind === 'blocked') {
    return null;
  }
  return (
    <div role="alert" className="error">
      <p>{errorMessage(error)}</p>
      {error.traceId && (
        <p>
          추적 ID: <code>{error.traceId}</code>
        </p>
      )}
      {onRetry && canRetry(error) && (
        <button type="button" onClick={onRetry} disabled={wait > 0}>
          {wait > 0 ? `다시 시도 (${wait}초 뒤)` : '다시 시도'}
        </button>
      )}
    </div>
  );
}

export function useCountdown(seconds: number, resetKey: unknown): number {
  const [left, setLeft] = useState(seconds);
  useEffect(() => {
    setLeft(seconds);
    if (seconds <= 0) {
      return;
    }
    const until = Date.now() + seconds * 1000;
    const timer = setInterval(() => {
      const remaining = Math.max(0, Math.ceil((until - Date.now()) / 1000));
      setLeft(remaining);
      if (remaining === 0) {
        clearInterval(timer);
      }
    }, 1000);
    return () => clearInterval(timer);
  }, [seconds, resetKey]);
  return left;
}
