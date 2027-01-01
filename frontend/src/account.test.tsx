// 로그인, 가입, 블로그 설정 화면과 공통 함수의 CSRF·재시도 규칙(설계 3.3, 3.4, 4.6).
import { QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { afterEach, expect, test, vi } from 'vitest';
import account from '../../contract/account.json';
import blog from '../../contract/blog.json';
import errors from '../../contract/errors.json';
import invalid from '../../contract/invalid.json';
import sessions from '../../contract/session.json';
import { createQueryClient } from './api/queryClient';
import { ApiError, request, resetCsrfToken } from './api/request';
import { routes } from './router';
import { resetVersion } from './shared/version';

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.useRealTimers();
  resetCsrfToken();
  resetVersion();
});

type Call = { method: string; path: string; token: string | undefined; body: unknown };

const json = (status: number, body: unknown, headers: Record<string, string> = {}) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json', ...headers } });

const refused = () => json(403, errors.find((example) => example.status === 403)!.body);

/** "메서드 경로" → 차례로 줄 응답. 마지막 응답은 반복한다. */
function server(routes: Record<string, (() => Response)[]>) {
  const calls: Call[] = [];
  vi.stubGlobal('fetch', async (path: string, init: RequestInit) => {
    const method = init.method!;
    calls.push({
      method,
      path,
      token: (init.headers as Record<string, string>)['X-CSRF-TOKEN'],
      body: typeof init.body === 'string' ? JSON.parse(init.body) : undefined,
    });
    const answers = routes[`${method} ${path}`];
    if (!answers) {
      throw new Error(`정하지 않은 요청: ${method} ${path}`);
    }
    return (answers.length > 1 ? answers.shift()! : answers[0])();
  });
  return calls;
}

const session = (body: object, token: string) => () => json(200, { ...body, csrfToken: token });

test('CSRF_INVALID면 토큰을 새로 받아 같은 요청을 한 번만 다시 보낸다', async () => {
  const calls = server({
    'GET /api/session': [session(sessions.member, 'old'), session(sessions.member, 'new')],
    'PUT /api/blog': [refused, () => json(200, blog)],
  });
  await request('/api/session');

  await expect(request('/api/blog', { method: 'PUT', body: { name: 'n' } })).resolves.toEqual(blog);

  expect(calls.map((call) => [call.method, call.token])).toEqual([
    ['GET', undefined],
    ['PUT', 'old'],
    ['GET', undefined],
    ['PUT', 'new'],
  ]);
  expect(calls[3].body).toEqual({ name: 'n' });
});

test('다시 보낸 것도 CSRF_INVALID면 멈추고 새로고침을 안내한다', async () => {
  const calls = server({ 'GET /api/session': [session(sessions.member, 't')], 'PUT /api/blog': [refused] });

  const error = await request('/api/blog', { method: 'PUT', body: {} }).catch((e: ApiError) => e);

  expect((error as ApiError).message).toContain('새로고침');
  expect(calls.map((call) => call.method)).toEqual(['PUT', 'GET', 'PUT']);
});

test.each([502, 503, 504])('JSON이 아닌 %i 조회는 두 번까지 다시 보낸다', async (status) => {
  vi.useFakeTimers();
  const calls = server({ 'GET /api/x': [() => new Response('<html>', { status })] });
  const done = createQueryClient(() => {})
    .fetchQuery({ queryKey: ['x'], queryFn: () => request('/api/x') })
    .catch(() => 'failed');

  await vi.advanceTimersByTimeAsync(10_000);

  expect(await done).toBe('failed');
  expect(calls).toHaveLength(3);
});

test.each([
  ['초', () => '31'],
  ['날짜', () => new Date(Date.now() + 120_000).toUTCString()],
])('Retry-After가 30초를 넘으면(%s) 자동으로 다시 보내지 않는다', async (_name, value) => {
  const calls = server({
    'GET /api/x': [() => json(503, { errorCode: 'SERVICE_UNAVAILABLE' }, { 'Retry-After': value() })],
  });

  const error = await createQueryClient(() => {})
    .fetchQuery({ queryKey: ['x'], queryFn: () => request('/api/x') })
    .catch((e: ApiError) => e);

  expect((error as ApiError).retryAfterSeconds).toBeGreaterThan(30);
  expect(calls).toHaveLength(1);
});

test('날짜 형식의 Retry-After는 초로 바꾼다', async () => {
  vi.useFakeTimers({ now: Date.parse('2027-01-01T00:00:00Z') });
  server({ 'GET /api/x': [() => json(429, { errorCode: 'X' }, { 'Retry-After': 'Fri, 01 Jan 2027 00:00:07 GMT' })] });

  const error = await request('/api/x').catch((e: ApiError) => e);

  expect((error as ApiError).retryAfterSeconds).toBe(7);
});

function open(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  const client = createQueryClient(() => void router.navigate('/login'));
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return router;
}

const heading = (name: string) => screen.findByRole('heading', { level: 1, name });
const field = (name: RegExp) => screen.getByRole('textbox', { name }) as HTMLInputElement;

test.each([
  ['anonymous', '/account', '/login', '로그인'],
  ['signup', '/posts', '/signup', '가입'],
  ['anonymous', '/signup', '/login', '로그인'],
  ['member', '/login', '/posts', '내 글'],
  ['member', '/signup', '/posts', '내 글'],
] as const)('%s이 %s를 열면 %s로 간다', async (state, path, moved, title) => {
  server({ 'GET /api/session': [session(sessions[state], 't')] });
  const router = open(path);

  await heading(title);

  expect(router.state.location.pathname).toBe(moved);
});

test('로그인 실패를 알리고 두 제공자로 가는 링크를 준다', async () => {
  server({ 'GET /api/session': [session(sessions.anonymous, 't')] });
  open('/login?error=LOGIN_FAILED');

  await heading('로그인');

  expect(screen.getByRole('alert').textContent).toBe('지금 로그인할 수 없어요.');
  expect(screen.getAllByRole('link').map((link) => link.getAttribute('href'))).toEqual(
    expect.arrayContaining(['/oauth2/authorization/kakao', '/oauth2/authorization/google']),
  );
});

test('가입의 422는 칸 옆에 이유를 보여주고 첫 칸으로 옮기며 입력을 지우지 않는다', async () => {
  const calls = server({
    'GET /api/session': [session(sessions.signup, 't')],
    'POST /api/signup': [
      () => json(422, invalid),
      () => json(409, { errorCode: 'HANDLE_TAKEN', message: '이미 쓰고 있는 주소예요.' }),
      () => json(201, sessions.member),
    ],
  });
  const router = open('/signup');
  await heading('가입');
  fireEvent.change(field(/블로그 주소/), { target: { value: 'ab' } });
  fireEvent.click(screen.getByRole('checkbox', { name: /이용약관/ }));

  fireEvent.click(screen.getByRole('button', { name: '가입하기' }));

  await waitFor(() => expect(document.activeElement).toBe(field(/닉네임 \(/)));
  expect(screen.getByText('입력해 주세요.')).toBeDefined();
  expect(screen.getByText('너무 짧아요.')).toBeDefined();
  expect(screen.getByText('너무 길어요.')).toBeDefined();
  expect(field(/블로그 주소/).value).toBe('ab');
  expect(field(/블로그 주소/).getAttribute('aria-invalid')).toBe('true');
  expect(calls.at(-1)!.body).toEqual({
    nickname: '', handle: 'ab', blogName: null, terms: true, privacy: false, age14: false,
  });

  fireEvent.click(screen.getByRole('button', { name: '가입하기' }));
  await screen.findByText('이미 쓰고 있는 주소예요.');
  expect(document.activeElement).toBe(field(/블로그 주소/));

  fireEvent.click(screen.getByRole('button', { name: '가입하기' }));
  await heading('내 글');
  expect(router.state.location.pathname).toBe('/posts');
});

test('블로그 설정을 저장하고, 실패한 저장은 사람이 다시 보낸다', async () => {
  const saved = { ...blog, name: '새 이름', theme: 'NIGHT' };
  const calls = server({
    'GET /api/session': [session(sessions.member, 't')],
    'GET /api/blog': [() => json(200, blog)],
    'PUT /api/blog': [() => json(503, { errorCode: 'BUSY', message: '다른 작업을 처리하고 있어요.' }),
      () => json(200, saved)],
  });
  open('/blog/settings');
  await heading('블로그 설정');
  const name = (await screen.findByRole('textbox', { name: /이름/ })) as HTMLInputElement;
  expect(name.value).toBe(blog.name);
  fireEvent.change(name, { target: { value: '새 이름' } });
  fireEvent.change(screen.getByRole('combobox'), { target: { value: 'NIGHT' } });

  fireEvent.click(screen.getByRole('button', { name: '저장' }));

  expect((await screen.findByRole('alert')).textContent).toContain('다른 작업을 처리하고 있어요.');
  expect(calls.filter((call) => call.method === 'PUT')).toHaveLength(1);
  expect(name.value).toBe('새 이름');
  fireEvent.click(screen.getByRole('button', { name: '다시 시도' }));
  expect((await screen.findByRole('status')).textContent).toBe('저장했어요.');
  expect(calls.filter((call) => call.method === 'PUT').map((call) => call.body)).toEqual(
    Array(2).fill({ name: '새 이름', intro: '', theme: 'NIGHT' }),
  );
});

test('계정 화면은 동의 내역을 보여주고 탈퇴 버튼은 아직 없다', async () => {
  server({ 'GET /api/session': [session(sessions.member, 't')], 'GET /api/account': [() => json(200, account)] });
  open('/account');

  await screen.findByText(/개인정보처리방침 · 버전/);

  expect(screen.getByText('카카오')).toBeDefined();
  expect(screen.queryByRole('button', { name: /탈퇴/ })).toBeNull();
});

test('로그아웃하면 로그인 화면으로 가고, 요청이 401이어도 로그인 화면으로 간다', async () => {
  const calls = server({
    'GET /api/session': [session(sessions.member, 't'), session(sessions.anonymous, 'u')],
    'DELETE /api/session': [() => new Response(null, { status: 204 })],
  });
  const router = open('/posts');
  await heading('내 글');

  fireEvent.click(screen.getByRole('button', { name: '로그아웃' }));

  await heading('로그인');
  expect(router.state.location.pathname).toBe('/login');
  expect(calls.find((call) => call.method === 'DELETE')!.token).toBe('t');
  cleanup();
  // 여기부터는 새로 연 페이지다.
  resetCsrfToken();

  server({
    'GET /api/session': [session(sessions.member, 't'), session(sessions.anonymous, 'u')],
    'GET /api/account': [() => json(401, { errorCode: 'LOGIN_REQUIRED' })],
  });
  const expired = open('/account');
  await heading('로그인');
  expect(expired.state.location.pathname).toBe('/login');
});
