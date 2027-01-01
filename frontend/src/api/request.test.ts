// 설계 4.6 표의 응답마다 공통 함수가 주는 결과를 확인한다.
import { afterEach, expect, test, vi } from 'vitest';
import contract from '../../../contract/errors.json';
import { canRetry, errorMessage } from '../shared/ErrorNotice';
import { newVersionAvailable, resetVersion } from '../shared/version';
import { createQueryClient } from './queryClient';
import { ApiError, request, TIMEOUT_MS, UPLOAD_TIMEOUT_MS } from './request';

afterEach(() => {
  vi.unstubAllGlobals();
  vi.useRealTimers();
  resetVersion();
});

function json(status: number, body: unknown, headers: Record<string, string> = {}) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...headers },
  });
}

function answer(...responses: (() => Response)[]) {
  let call = 0;
  const fetch = vi.fn(async () => responses[Math.min(call++, responses.length - 1)]());
  vi.stubGlobal('fetch', fetch);
  return fetch;
}

async function failure(promise: Promise<unknown>): Promise<ApiError> {
  const error = await promise.then(() => null, (e) => e);
  expect(error).toBeInstanceOf(ApiError);
  return error as ApiError;
}

test.each(contract)('$status $body.errorCode 응답을 그대로 읽는다', async ({ status, body }) => {
  answer(() => json(status, body));

  const error = await failure(request('/api/x'));

  expect([error.kind, error.status, error.code, error.traceId]).toEqual(['api', status, body.errorCode, body.traceId]);
});

const api = (status: number, code: string, message = '서버 문구') =>
  new ApiError('api', status, code, message);

test.each([
  [api(401, 'LOGIN_REQUIRED'), '서버 문구', false],
  [api(403, 'CSRF_INVALID'), '서버 문구', false],
  [api(404, 'NOT_FOUND'), '없거나 볼 수 없는 내용이에요.', false],
  [api(409, 'EDIT_CONFLICT'), '서버 문구', false],
  [api(413, 'PAYLOAD_TOO_LARGE'), '내용이 너무 커요.', false],
  [api(422, 'INVALID_INPUT'), '서버 문구', false],
  [api(429, 'TOO_MANY_REQUESTS'), '서버 문구', true],
  [api(500, 'INTERNAL_ERROR'), '서버 문구', true],
  [api(503, 'SERVICE_UNAVAILABLE'), '서버 문구', true],
])('%s의 화면 문구', (error, message, retry) => {
  expect([errorMessage(error), canRetry(error)]).toEqual([message, retry]);
});

test('422의 fields, 409의 details, 429의 Retry-After를 넘긴다', async () => {
  const fields = [{ name: 'title', reason: 'TOO_LONG' }];
  answer(() => json(429, { errorCode: 'TOO_MANY_REQUESTS', fields, details: { a: 1 } }, { 'Retry-After': '7' }));

  const error = await failure(request('/api/x'));

  expect([error.fields, error.details, error.retryAfterSeconds]).toEqual([fields, { a: 1 }, 7]);
});

test('연결이 끊기면 network', async () => {
  vi.stubGlobal('fetch', async () => {
    throw new TypeError('Failed to fetch http://10.0.0.1/internal');
  });

  const error = await failure(request('/api/x'));

  expect([error.kind, error.message]).toEqual(['network', '서버에 연결하지 못했어요.']);
});

test.each([
  ['조회', {}, TIMEOUT_MS],
  ['이미지 올리기', { method: 'POST', body: new FormData() }, UPLOAD_TIMEOUT_MS],
])('%s는 정한 시간이 지나면 timeout', async (_name, options, limit) => {
  vi.useFakeTimers();
  vi.stubGlobal('fetch', (_path: string, init: RequestInit) =>
    new Promise((_resolve, reject) => init.signal!.addEventListener('abort', () => reject(new Error('aborted')))));
  let settled: ApiError | null = null;
  void request('/api/x', options).catch((error) => (settled = error));

  await vi.advanceTimersByTimeAsync(limit - 1);
  expect(settled).toBeNull();
  await vi.advanceTimersByTimeAsync(1);

  expect(settled!.kind).toBe('timeout');
});

test.each([200, 500, 502, 503])('JSON이 아닌 %i 응답은 본문을 읽지 않는다', async (status) => {
  const response = new Response('<script>alert(1)</script>', {
    status,
    headers: { 'Content-Type': 'text/html' },
  });
  answer(() => response);

  const error = await failure(request('/api/x'));

  expect([error.kind, error.status]).toEqual(['invalid', status]);
  expect(error.message).not.toContain('script');
  expect(response.bodyUsed).toBe(false);
});

test('204는 값이 없고, 본문이 있는 요청은 JSON으로 보낸다', async () => {
  const fetch = answer(() => new Response(null, { status: 204 }));

  expect(await request('/api/x', { method: 'PUT', body: { a: 1 } })).toBeUndefined();
  expect(fetch).toHaveBeenCalledWith('/api/x', expect.objectContaining({
    body: '{"a":1}',
    headers: { Accept: 'application/json', 'Content-Type': 'application/json' },
  }));
});

test('X-App-Version이 처음 값과 달라지면 새 버전으로 본다', async () => {
  answer(
    () => json(200, {}, { 'X-App-Version': 'aaa' }),
    () => json(200, {}, { 'X-App-Version': 'aaa' }),
    () => json(200, {}, { 'X-App-Version': 'bbb' }),
  );

  await request('/api/x');
  await request('/api/x');
  expect(newVersionAvailable()).toBe(false);
  await request('/api/x');
  expect(newVersionAvailable()).toBe(true);
});

const unavailable = () => json(503, { errorCode: 'SERVICE_UNAVAILABLE' }, { 'Retry-After': '30' });

test('503 조회는 Retry-After만큼 기다려 두 번까지만 다시 보낸다', async () => {
  vi.useFakeTimers();
  const fetch = answer(unavailable);
  const client = createQueryClient(() => {});
  const done = client.fetchQuery({ queryKey: ['x'], queryFn: () => request('/api/x') }).catch(() => 'failed');

  await vi.advanceTimersByTimeAsync(29_999);
  expect(fetch).toHaveBeenCalledTimes(1);
  await vi.advanceTimersByTimeAsync(1);
  expect(fetch).toHaveBeenCalledTimes(2);
  await vi.advanceTimersByTimeAsync(120_000);

  expect(fetch).toHaveBeenCalledTimes(3);
  expect(await done).toBe('failed');
});

test.each([
  ['500', () => json(500, { errorCode: 'INTERNAL_ERROR' })],
  ['JSON이 아닌 503', () => new Response('', { status: 503 })],
  ['429', () => json(429, { errorCode: 'TOO_MANY_REQUESTS' }, { 'Retry-After': '1' })],
])('%s 조회는 자동으로 다시 보내지 않는다', async (_name, response) => {
  const fetch = answer(response);
  const client = createQueryClient(() => {});

  await failure(client.fetchQuery({ queryKey: ['x'], queryFn: () => request('/api/x') }));

  expect(fetch).toHaveBeenCalledTimes(1);
});

test('쓰기는 503이어도 다시 보내지 않는다', async () => {
  const fetch = answer(unavailable);
  const client = createQueryClient(() => {});
  const mutation = client.getMutationCache().build(client, {
    mutationFn: () => request('/api/x', { method: 'POST' }),
  });

  await failure(mutation.execute(undefined));

  expect(fetch).toHaveBeenCalledTimes(1);
});

test('401이면 로그인으로 옮기고, 내용을 지켜야 하는 요청은 남는다', async () => {
  answer(() => json(401, { errorCode: 'LOGIN_REQUIRED' }));
  const moved = vi.fn();
  const client = createQueryClient(moved);
  const queryFn = () => request('/api/x');

  await failure(client.fetchQuery({ queryKey: ['editor'], queryFn, meta: { stayOnLoginRequired: true } }));
  expect(moved).not.toHaveBeenCalled();
  await failure(client.fetchQuery({ queryKey: ['list'], queryFn }));
  expect(moved).toHaveBeenCalledTimes(1);
});
