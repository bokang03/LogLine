import { QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { afterEach, expect, test, vi } from 'vitest';
import contract from '../../contract/post.json';
import session from '../../contract/session.json';
import { createQueryClient } from './api/queryClient';
import { resetCsrfToken } from './api/request';
import { routes } from './router';

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  resetCsrfToken();
});

const item = contract.list.items[0];
type Reply = { status?: number; body?: unknown };

/** "메서드 주소" → 응답. 받은 요청을 적는다. */
function server(replies: Record<string, Reply | (() => Reply)>) {
  const calls: { call: string; body: unknown }[] = [];
  vi.stubGlobal('fetch', async (path: string, init: RequestInit) => {
    const call = `${init.method} ${path}`;
    calls.push({ call, body: init.body ? JSON.parse(init.body as string) : undefined });
    const found = replies[call];
    if (!found) {
      throw new Error(`unexpected ${call}`);
    }
    const { status = 200, body } = typeof found === 'function' ? found() : found;
    return new Response(status === 204 ? null : JSON.stringify(body), {
      status,
      headers: { 'Content-Type': 'application/json' },
    });
  });
  return calls;
}

function open(path = '/posts') {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  const client = createQueryClient(() => {});
  client.setQueryData(['session'], session.member);
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
}

const page = (items: unknown[], nextCursor: string | null = null) => ({ body: { items, nextCursor } });

test('목록을 보여주고 고르는 칸이 있다. 글쓰기와 고치기 링크는 없다', async () => {
  server({ 'GET /api/posts?filter=all': { body: contract.list } });
  open();

  expect(await screen.findByRole('heading', { level: 2, name: '첫 글' })).toBeDefined();
  const filters = within(screen.getByRole('navigation', { name: '글 목록 고르기' })).getAllByRole('link');
  expect(filters.map((link) => link.textContent)).toEqual(['전체', '임시저장', '발행', '휴지통']);
  const hrefs = screen.getAllByRole('link').map((link) => link.getAttribute('href'));
  expect(hrefs.filter((href) => href?.match(/new|edit/))).toEqual([]);
});

test('공개 범위를 바꾸고 다시 읽는다', async () => {
  let visibility = 'PUBLIC';
  const calls = server({
    'GET /api/posts?filter=all': () => page([{ ...item, visibility }]),
    [`PUT /api/posts/${item.id}/visibility`]: () => {
      visibility = 'UNLISTED';
      return { body: contract.share };
    },
  });
  open();

  fireEvent.change(await screen.findByLabelText('첫 글 공개 범위'), { target: { value: 'UNLISTED' } });

  expect(await screen.findByRole('button', { name: '새 링크 만들기' })).toBeDefined();
  expect(calls.find((c) => c.call.startsWith('PUT'))?.body).toEqual({ visibility: 'UNLISTED' });
});

test('링크를 복사한다. 복사하지 못해도 주소를 보여준다', async () => {
  const writeText = vi.fn().mockResolvedValueOnce(undefined).mockRejectedValueOnce(new Error('no'));
  Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
  server({
    'GET /api/posts?filter=all': { body: contract.list },
    [`GET /api/posts/${item.id}`]: { body: contract.detail },
  });
  open();

  fireEvent.click(await screen.findByRole('button', { name: '링크 복사' }));
  expect(await screen.findByText('링크를 복사했어요.')).toBeDefined();
  expect(writeText).toHaveBeenCalledWith(contract.detail.share.url);

  fireEvent.click(screen.getByRole('button', { name: '링크 복사' }));
  expect(await screen.findByText('아래 주소를 복사해 주세요.')).toBeDefined();
  expect((screen.getByLabelText('첫 글 주소') as HTMLInputElement).value).toBe(contract.detail.share.url);
});

test('새 링크는 예전 링크가 끊긴다고 알리고 확인받는다', async () => {
  const calls = server({
    'GET /api/posts?filter=all': page([{ ...item, visibility: 'UNLISTED' }]),
    [`POST /api/posts/${item.id}/share-link`]: { body: contract.share },
  });
  open();

  fireEvent.click(await screen.findByRole('button', { name: '새 링크 만들기' }));
  const dialog = screen.getByRole('alertdialog');
  expect(dialog.textContent).toContain('예전 링크로는 더 볼 수 없게 돼요.');
  fireEvent.click(within(dialog).getByRole('button', { name: '취소' }));
  expect(screen.queryByRole('alertdialog')).toBeNull();
  expect(calls.filter((c) => c.call.startsWith('POST'))).toEqual([]);

  fireEvent.click(screen.getByRole('button', { name: '새 링크 만들기' }));
  fireEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: '새 링크 만들기' }));
  expect(((await screen.findByLabelText('첫 글 주소')) as HTMLInputElement).value).toBe(contract.share.url);
  expect(calls.filter((c) => c.call.startsWith('POST'))).toHaveLength(1);
});

test('영구 삭제는 제목과 되돌릴 수 없음을 보이고 확인받는다', async () => {
  const trashed = { ...item, trashedAt: '2027-01-02T00:00:00Z', purgeAt: '2027-02-01T00:00:00Z' };
  let items = [trashed];
  const calls = server({
    'GET /api/posts?filter=trash': () => page(items),
    [`DELETE /api/posts/${item.id}`]: () => {
      items = [];
      return { status: 204 };
    },
  });
  open('/posts?filter=trash');

  fireEvent.click(await screen.findByRole('button', { name: '영구 삭제' }));
  const dialog = screen.getByRole('alertdialog');
  expect(dialog.textContent).toContain('‘첫 글’ 글을 영구 삭제할까요? 되돌릴 수 없어요.');
  fireEvent.click(within(dialog).getByRole('button', { name: '취소' }));
  expect(calls.filter((c) => c.call.startsWith('DELETE'))).toEqual([]);

  fireEvent.click(screen.getByRole('button', { name: '영구 삭제' }));
  fireEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: '영구 삭제' }));
  expect(await screen.findByText('글이 없어요.')).toBeDefined();
  expect(screen.queryByRole('button', { name: '복원' })).toBeNull();
});

test('휴지통으로 옮기고 복원한다', async () => {
  const calls = server({
    'GET /api/posts?filter=all': { body: contract.list },
    'GET /api/posts?filter=trash': page([{ ...item, trashedAt: '2027-01-02T00:00:00Z' }]),
    [`PUT /api/posts/${item.id}/trash`]: { status: 204 },
    [`DELETE /api/posts/${item.id}/trash`]: { status: 204 },
  });
  open();
  fireEvent.click(await screen.findByRole('button', { name: '휴지통으로' }));
  await vi.waitFor(() => expect(calls.filter((c) => c.call.startsWith('GET'))).toHaveLength(2));

  fireEvent.click(screen.getByRole('link', { name: '휴지통' }));
  fireEvent.click(await screen.findByRole('button', { name: '복원' }));
  await vi.waitFor(() => expect(calls.map((c) => c.call)).toContain(`DELETE /api/posts/${item.id}/trash`));
});

test('중단된 글은 사유를 보이고 넓게 공개할 수 없다', async () => {
  server({
    'GET /api/posts?filter=all': page([{ ...item, visibility: 'PRIVATE', suspended: true }]),
    [`GET /api/posts/${item.id}`]: {
      body: { ...contract.detail, suspension: { notice: '신고가 인정됐어요', since: '2027-01-01T00:00:00Z' } },
    },
  });
  open();

  expect(await screen.findByText(/사유: 신고가 인정됐어요/)).toBeDefined();
  const options = screen.getAllByRole('option') as HTMLOptionElement[];
  expect(options.map((o) => [o.value, o.disabled])).toEqual([['PUBLIC', true], ['UNLISTED', true], ['PRIVATE', false]]);
});

test('더 읽는 사이에 순서가 바뀌어도 같은 글이 두 번 보이지 않는다', async () => {
  server({
    'GET /api/posts?filter=all': page([item, { ...item, id: 2, title: '둘째' }], 'next'),
    'GET /api/posts?filter=all&cursor=next': page([{ ...item, id: 2, title: '둘째' }, { ...item, id: 3, title: '셋째' }]),
  });
  open();

  fireEvent.click(await screen.findByRole('button', { name: '더 보기' }));

  expect(await screen.findByRole('heading', { name: '셋째' })).toBeDefined();
  expect(screen.getAllByRole('heading', { level: 2 }).map((h) => h.textContent)).toEqual(['첫 글', '둘째', '셋째']);
});

test('실패하면 서버의 안내를 보여주고 목록을 다시 읽는다', async () => {
  const calls = server({
    'GET /api/posts?filter=all': { body: contract.list },
    [`PUT /api/posts/${item.id}/trash`]: {
      status: 503,
      body: { errorCode: 'BUSY', message: '다른 작업을 처리하고 있어요.', traceId: 't', fields: [], details: {} },
    },
  });
  open();

  fireEvent.click(await screen.findByRole('button', { name: '휴지통으로' }));

  expect(await screen.findByText('다른 작업을 처리하고 있어요.')).toBeDefined();
  await vi.waitFor(() => expect(calls.filter((c) => c.call.startsWith('GET'))).toHaveLength(2));
});
