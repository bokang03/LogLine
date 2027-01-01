// 422의 이유를 칸 옆에 보여주고 첫 칸으로 옮긴다. 입력은 지우지 않는다(설계 4.6).
import { useEffect, useRef } from 'react';
import type { ApiError } from '../api/request';
import { ErrorNotice, useCountdown } from './ErrorNotice';

const REASONS: Record<string, string> = {
  REQUIRED: '입력해 주세요.',
  TOO_SHORT: '너무 짧아요.',
  TOO_LONG: '너무 길어요.',
  TOO_MANY: '너무 많아요.',
  FORMAT: '쓸 수 없는 글자가 있어요.',
  RANGE: '범위를 벗어났어요.',
};

/** 칸 이름 → 보여줄 문구. byCode는 fields 없이 코드만 오는 오류를 붙일 칸이다. */
export function fieldErrors(error: ApiError | null, byCode: Record<string, string> = {}): Record<string, string> {
  if (!error) {
    return {};
  }
  const result: Record<string, string> = {};
  for (const field of error.fields) {
    result[field.name] = REASONS[field.reason] ?? '확인해 주세요.';
  }
  const name = error.code ? byCode[error.code] : undefined;
  if (name) {
    result[name] = error.message;
  }
  return result;
}

/** 오류가 생기면 화면에서 가장 앞에 있는 틀린 칸으로 옮긴다. */
export function useFocusFirstError(errors: Record<string, string>, error: unknown) {
  const form = useRef<HTMLFormElement>(null);
  useEffect(() => {
    const first = Array.from(form.current?.elements ?? []).find(
      (element) => (element as HTMLInputElement).name in errors,
    );
    (first as HTMLElement | undefined)?.focus();
    // errors는 error에서 나오므로 error가 바뀔 때만 옮긴다.
  }, [error]);
  return form;
}

export function FieldMessage({ errors, name }: { errors: Record<string, string>; name: string }) {
  return errors[name] ? (
    <span id={`${name}-error`} className="field-error">
      {errors[name]}
    </span>
  ) : null;
}

/** 저장 버튼. 429면 Retry-After 동안 끈다. */
export function SubmitButton({ label, pending, error }: { label: string; pending: boolean; error: ApiError | null }) {
  const wait = useCountdown(error?.status === 429 ? (error.retryAfterSeconds ?? 0) : 0, error);
  return (
    <button type="submit" disabled={pending || wait > 0}>
      {wait > 0 ? `${label} (${wait}초 뒤)` : label}
    </button>
  );
}

/** 칸에 붙이지 못한 오류. 422가 아니면 안내와 추적 ID를 보여주고, 다시 보낼지는 사람이 정한다. */
export function FormError({ error, errors, onRetry }: {
  error: ApiError | null;
  errors: Record<string, string>;
  onRetry: () => void;
}) {
  if (!error || Object.keys(errors).length > 0) {
    return null;
  }
  return <ErrorNotice error={error} onRetry={onRetry} />;
}
