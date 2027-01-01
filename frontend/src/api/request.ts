// 서버 요청은 모두 여기를 지난다. fetch는 api/ 밖에서 부르지 않는다(설계 4.6).
import { observeVersion } from '../shared/version';

export type FieldError = { name: string; reason: string };

/** api: 설계 3.1의 오류 응답, invalid: JSON이 아닌 응답, network: 연결 끊김, timeout: 시간 초과 */
export type ErrorKind = 'api' | 'invalid' | 'network' | 'timeout';

export class ApiError extends Error {
  constructor(
    readonly kind: ErrorKind,
    readonly status: number | null,
    readonly code: string | null,
    message: string,
    readonly traceId: string | null = null,
    readonly fields: FieldError[] = [],
    readonly details: Record<string, unknown> = {},
    readonly retryAfterSeconds: number | null = null,
  ) {
    super(message);
    this.name = 'ApiError';
  }
}

export const TIMEOUT_MS = 15_000;
export const UPLOAD_TIMEOUT_MS = 60_000;

export type RequestOptions = { method?: string; body?: unknown; timeoutMs?: number };

// 세션 응답이 준 CSRF 토큰. 로그인과 가입 때 바뀌며 그 응답에 새 값이 들어 있다.
let csrfToken: string | null = null;

/** 시험에서만 쓴다. */
export function resetCsrfToken(): void {
  csrfToken = null;
}

export async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  try {
    return await send<T>(path, options);
  } catch (error) {
    if (!(error instanceof ApiError && error.code === 'CSRF_INVALID')) {
      throw error;
    }
    // 거부된 요청은 처리되지 않았으므로 토큰을 새로 받아 한 번만 다시 보내도 안전하다.
    await send('/api/session', {});
    return send<T>(path, options);
  }
}

async function send<T>(path: string, options: RequestOptions): Promise<T> {
  const { method = 'GET', body, timeoutMs = body instanceof FormData ? UPLOAD_TIMEOUT_MS : TIMEOUT_MS } = options;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (body !== undefined && !(body instanceof FormData)) {
    headers['Content-Type'] = 'application/json';
  }
  if (method !== 'GET' && csrfToken) {
    headers['X-CSRF-TOKEN'] = csrfToken;
  }
  try {
    const response = await fetch(path, {
      method,
      headers,
      body: body === undefined || body instanceof FormData ? body : JSON.stringify(body),
      signal: controller.signal,
    });
    observeVersion(response.headers.get('X-App-Version'));
    if (response.status === 204) {
      return undefined as T;
    }
    if (!response.headers.get('Content-Type')?.startsWith('application/json')) {
      // 본문을 읽지 않는다. 프록시나 서버의 HTML이 화면에 들어가지 않게 한다.
      throw invalid(response);
    }
    let json: unknown;
    try {
      json = await response.json();
    } catch (error) {
      if (controller.signal.aborted) {
        throw error;
      }
      throw invalid(response);
    }
    if (response.ok) {
      const token = (json as { csrfToken?: unknown } | null)?.csrfToken;
      if (typeof token === 'string') {
        csrfToken = token;
      }
      return json as T;
    }
    const failure = json as Partial<{
      errorCode: string;
      message: string;
      traceId: string;
      fields: FieldError[];
      details: Record<string, unknown>;
    }> | null;
    if (!failure?.errorCode) {
      throw invalid(response);
    }
    throw new ApiError(
      'api',
      response.status,
      failure.errorCode,
      failure.message ?? '',
      failure.traceId ?? null,
      failure.fields ?? [],
      failure.details ?? {},
      retryAfter(response),
    );
  } catch (error) {
    if (error instanceof ApiError) {
      throw error;
    }
    const kind = controller.signal.aborted ? 'timeout' : 'network';
    throw new ApiError(kind, null, null, '서버에 연결하지 못했어요.');
  } finally {
    clearTimeout(timer);
  }
}

function invalid(response: Response): ApiError {
  return new ApiError(
    'invalid',
    response.status,
    null,
    '서버에 연결하지 못했어요.',
    response.headers.get('X-Trace-Id'),
    [],
    {},
    retryAfter(response),
  );
}

/** 초 또는 날짜 형식의 Retry-After를 초로 바꾼다. */
function retryAfter(response: Response): number | null {
  const value = response.headers.get('Retry-After');
  if (!value) {
    return null;
  }
  if (/^\d+$/.test(value)) {
    return Number(value);
  }
  const until = Date.parse(value);
  return Number.isNaN(until) ? null : Math.max(0, Math.ceil((until - Date.now()) / 1000));
}
