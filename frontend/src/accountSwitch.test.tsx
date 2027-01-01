// 다른 탭에서 계정이 바뀐 탭은 새로고침할 때까지 아무것도 바꾸지 않는다(설계 4.6, R2).
import { QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { afterEach, expect, test, vi } from 'vitest';
import blog from '../../contract/blog.json';
import errors from '../../contract/errors.json';
import sessions from '../../contract/session.json';
import { createQueryClient } from './api/queryClient';
import { ApiError, request, resetCsrfToken } from './api/request';
import { routes } from './router';
import { resetVersion } from './shared/version';

const MESSAGE = '다른 계정으로 로그인되어 있어요. 새로고침해 주세요.';

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  resetCsrfToken();
  resetVersion();
});

const json = (status: number, body: unknown, handle?: string) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...(handle && { 'X-Member-Handle': handle }) },
  });
const refused = () => json(403, errors.find((example) => example.status === 403)!.body);
const session = (body: object, token = 't') => () => json(200, { ...body, csrfToken: token });
const saved = () => json(200, blog);

const other = { ...sessions.member, member: { ...sessions.member.member, handle: 'someone_else' } };

/** "메서드 경로" → 차례로 줄 응답. 마지막 응답은 반복한다. calls에는 보낸 요청이 쌓인다. */
function server(answers: Record<string, (() => Response)[]>) {
  const calls: string[] = [];
  vi.stubGlobal('fetch', async (path: string, init: RequestInit) => {
    const call = `${init.method} ${path}`;
    calls.push(call);
    const list = answers[call];
    if (!list) {
      throw new Error(`정하지 않은 요청: ${call}`);
    }
    return (list.length > 1 ? list.shift()! : list[0])();
  });
  return calls;
}

const put = () => request('/api/blog', { method: 'PUT', body: { name: 'n' } }).catch((e: ApiError) => e);
const writes = (calls: string[]) => calls.filter((call) => !call.startsWith('GET'));

test.each([
  ['다른 회원', sessions.member, other],
  ['가입 전의 다른 사람', sessions.signup, sessions.signup],
  ['가입 전이던 탭에서 회원', sessions.signup, sessions.member],
  ['회원이던 탭에서 가입 전', sessions.member, sessions.signup],
])('%s이 되면 다시 보내지 않고, 그 뒤의 변경 요청도 보내지 않는다', async (_name, before, after) => {
  const calls = server({
    'GET /api/session': [session(before), session(after, 'new')],
    'PUT /api/blog': [refused, saved],
    'DELETE /api/session': [() => new Response(null, { status: 204 })],
  });
  await request('/api/session');

  expect(((await put()) as ApiError).message).toBe(MESSAGE);
  expect(((await put()) as ApiError).message).toBe(MESSAGE);
  await request('/api/session', { method: 'DELETE' }).catch(() => {});

  expect(writes(calls)).toEqual(['PUT /api/blog']);
});

test('로그인이 풀렸으면 한 번 다시 보내 401로 로그인을 안내하고, 다시 읽은 세션이 기준을 바꾸지 않는다', async () => {
  const calls = server({
    'GET /api/session': [session(sessions.member), session(sessions.anonymous, 'u'), session(other, 'v')],
    'PUT /api/blog': [refused, () => json(401, { errorCode: 'LOGIN_REQUIRED', message: '로그인이 필요해요.' }), saved],
  });
  await request('/api/session');

  expect(((await put()) as ApiError).code).toBe('LOGIN_REQUIRED');
  expect(writes(calls)).toHaveLength(2);

  // 401 뒤에 로그인 화면이 세션을 다시 읽었더니 다른 사람이다.
  await request('/api/session').catch(() => {});
  expect(((await put()) as ApiError).message).toBe(MESSAGE);
  expect(writes(calls)).toHaveLength(2);
});

test('이 탭에서 가입을 마친 뒤의 저장과 로그아웃한 뒤의 로그인 화면은 정상이다', async () => {
  const calls = server({
    'GET /api/session': [session(sessions.signup), session(sessions.member, 'm'), session(sessions.anonymous)],
    'POST /api/signup': [() => json(201, { ...sessions.member, csrfToken: 'm' })],
    'PUT /api/blog': [refused, saved],
    'DELETE /api/session': [() => new Response(null, { status: 204 })],
  });
  await request('/api/session');
  await request('/api/signup', { method: 'POST', body: {} });

  expect(await put()).toEqual(blog);
  await request('/api/session', { method: 'DELETE' });
  await request('/api/session');
  expect(await put()).toEqual(blog);
  expect(writes(calls)).toHaveLength(5);
});

function open(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  const client = createQueryClient(() => void router.navigate('/login'));
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return client;
}

test('다른 계정이 된 뒤 저장을 두 번 눌러도 보내지 않고, 입력과 화면의 주소를 그대로 둔다', async () => {
  const calls = server({
    'GET /api/session': [session(sessions.member), session(other, 'new')],
    'GET /api/blog': [saved],
    'PUT /api/blog': [refused, saved],
  });
  open('/blog/settings');
  const intro = (await screen.findByRole('textbox', { name: /소개/ })) as HTMLTextAreaElement;
  fireEvent.change(intro, { target: { value: '내가 적은 소개' } });
  const button = screen.getByRole('button', { name: '저장' });

  fireEvent.click(button);
  expect((await screen.findByRole('alert')).textContent).toBe(MESSAGE);
  await waitFor(() => expect((button as HTMLButtonElement).disabled).toBe(false));
  fireEvent.click(button);
  await new Promise((resolve) => setTimeout(resolve, 50));

  expect(writes(calls)).toEqual(['PUT /api/blog']);
  expect(intro.value).toBe('내가 적은 소개');
  expect(screen.getAllByRole('alert')).toHaveLength(1);
  expect(screen.getByRole('link', { name: `@${blog.handle}` })).toBeDefined();
});

test.each([
  ['본문에 주소가 없는 목록', () => json(200, [{ title: '남의 글' }], 'someone_else')],
  ['오류 응답', () => json(404, { errorCode: 'NOT_FOUND', message: 'x' }, 'someone_else')],
  ['JSON이 아닌 응답', () => new Response('<p>', { status: 502, headers: { 'X-Member-Handle': 'someone_else' } })],
])('다른 회원에게 답한 %s은 쓰지 않고 막는다', async (_name, answer) => {
  const calls = server({
    'GET /api/session': [session(sessions.member)],
    'GET /api/posts': [answer],
    'PUT /api/blog': [saved],
  });
  await request('/api/session');

  expect(((await request('/api/posts').catch((e: ApiError) => e)) as ApiError).message).toBe(MESSAGE);
  await put();

  expect(writes(calls)).toEqual([]);
});

test('같은 회원의 응답, 가입과 로그아웃의 응답은 막지 않는다', async () => {
  const mine = sessions.member.member.handle;
  server({
    'GET /api/session': [session(sessions.signup), () => json(200, sessions.anonymous)],
    'POST /api/signup': [() => json(201, sessions.member, mine)],
    'GET /api/posts': [() => json(200, [], mine)],
    'DELETE /api/session': [() => new Response(null, { status: 204, headers: { 'X-Member-Handle': mine } })],
  });
  await request('/api/session');
  await request('/api/signup', { method: 'POST', body: {} });
  await expect(request('/api/posts')).resolves.toEqual([]);
  await request('/api/session', { method: 'DELETE' });
  await expect(request('/api/session')).resolves.toEqual(sessions.anonymous);
});

test('다시 읽은 블로그가 다른 계정의 것이면 화면에 넣지 않고 막는다', async () => {
  const calls = server({
    'GET /api/session': [session(sessions.member)],
    'GET /api/blog': [saved, () => json(200, { ...blog, name: '남의 블로그' }, 'someone_else')],
    'PUT /api/blog': [saved],
  });
  const client = open('/blog/settings');
  await screen.findByRole('link', { name: `@${blog.handle}` });

  await client.refetchQueries({ queryKey: ['blog'] });

  expect((await screen.findByRole('alert')).textContent).toBe(MESSAGE);
  expect(screen.getByRole('link', { name: `@${blog.handle}` })).toBeDefined();
  fireEvent.click(screen.getByRole('button', { name: '저장' }));
  await new Promise((resolve) => setTimeout(resolve, 50));
  expect(writes(calls)).toEqual([]);
});

test('로그인을 취소하고 돌아오면 알린다', async () => {
  server({ 'GET /api/session': [session(sessions.anonymous)] });
  open('/login?error=CANCELLED');

  expect(await screen.findByText('로그인을 취소했어요.')).toBeDefined();
});
