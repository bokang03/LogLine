/// <reference types="vite/client" />
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { createMemoryRouter, type RouteObject } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { afterEach, expect, test, vi } from 'vitest';
import { ApiError } from './api/request';
import contract from '../../contract/session.json';
import { routes } from './router';
import { ErrorNotice } from './shared/ErrorNotice';
import { page } from './shared/page';
import { installPreloadErrorHandler } from './shared/preloadError';
import { setUnsaved } from './shared/unsaved';
import { observeVersion, resetVersion } from './shared/version';

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.useRealTimers();
  setUnsaved(false);
  resetVersion();
  sessionStorage.clear();
});

function open(path: string, table: RouteObject[] = routes) {
  const router = createMemoryRouter(table, { initialEntries: [path] });
  const client = new QueryClient();
  client.setQueryData(['session'], contract.member);
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return router;
}

const heading = () => screen.getByRole('heading', { level: 1 }).textContent;

test.each([
  ['/posts', '내 글'],
  ['/posts/3/edit', '글쓰기'],
  ['/timelines/new', '타임라인 만들기'],
  ['/reports/new', '신고'],
  ['/admin/reports/1', '신고 처리'],
])('%s는 준비 중', (path, title) => {
  open(path);

  expect(heading()).toBe(title);
  expect(screen.getByText('준비 중이에요.')).toBeDefined();
});

test('모르는 경로는 없는 화면', () => {
  open('/posts/abc/def');

  expect(heading()).toBe('없는 화면이에요');
});

test('화면을 그리다 난 오류는 내부 내용 없이 알린다', () => {
  vi.spyOn(console, 'error').mockImplementation(() => {});
  vi.spyOn(console, 'warn').mockImplementation(() => {});
  const Broken = () => {
    throw new Error('http://10.0.0.1/assets/app/secret.js');
  };
  open('/', [{ ...routes[0], element: <Broken /> }]);

  expect(screen.getByRole('alert').textContent).toBe('화면에 문제가 생겼어요.');
  expect(document.body.textContent).not.toMatch(/10\.0\.0\.1|secret|Error|at /);
});

test('새 버전은 저장하지 않은 글이 없으면 다음 이동에서 새로 읽는다', async () => {
  const reload = vi.spyOn(page, 'reload').mockImplementation(() => {});
  const router = open('/posts');
  await act(async () => {
    observeVersion('a');
    observeVersion('b');
  });
  expect(reload).not.toHaveBeenCalled();

  await act(() => router.navigate('/timelines'));

  expect(reload).toHaveBeenCalledTimes(1);
});

test('글을 쓰는 중에는 새로 읽지 않고 알린다', async () => {
  const reload = vi.spyOn(page, 'reload').mockImplementation(() => {});
  const router = open('/posts/new');
  setUnsaved(true);
  await act(async () => {
    observeVersion('a');
    observeVersion('b');
  });
  await act(() => router.navigate('/timelines'));

  expect(reload).not.toHaveBeenCalled();
  expect(screen.getByRole('status').textContent).toBe('새 버전이 있어요. 저장한 뒤 새로고침해 주세요.');
});

test('나중에 받는 파일이 없으면 한 번만 새로고침하고 그다음은 오류 화면', async () => {
  const reload = vi.spyOn(page, 'reload').mockImplementation(() => {});
  vi.spyOn(console, 'error').mockImplementation(() => {});
  vi.spyOn(console, 'warn').mockImplementation(() => {});
  const remove = installPreloadErrorHandler();
  const first = new Event('vite:preloadError', { cancelable: true });
  const second = new Event('vite:preloadError', { cancelable: true });

  window.dispatchEvent(first);
  window.dispatchEvent(second);
  remove();

  expect(reload).toHaveBeenCalledTimes(1);
  expect([first.defaultPrevented, second.defaultPrevented]).toEqual([true, false]);
  const Broken = () => {
    throw new TypeError('Failed to fetch dynamically imported module');
  };
  open('/', [{ ...routes[0], element: <Broken /> }]);
  expect(screen.getByRole('alert').textContent).toBe('화면을 불러오지 못했어요.');
});

test('429는 Retry-After 동안 버튼을 끄고 남은 시간을 보여준다', () => {
  vi.useFakeTimers();
  const retry = vi.fn();
  render(<ErrorNotice onRetry={retry}
    error={new ApiError('api', 429, 'TOO_MANY_REQUESTS', '요청이 너무 많아요.', 'trace-1', [], {}, 2)} />);
  const button = screen.getByRole('button') as HTMLButtonElement;

  expect([button.disabled, button.textContent]).toEqual([true, '다시 시도 (2초 뒤)']);
  act(() => vi.advanceTimersByTime(2000));
  fireEvent.click(button);

  expect([button.disabled, retry.mock.calls.length]).toEqual([false, 1]);
  expect(screen.getByText('trace-1')).toBeDefined();
});

// 서버 HTML을 그리는 길과 공통 함수를 피하는 요청을 막는다(설계 4.6).
test('src에는 HTML을 직접 넣는 코드가 없고 fetch는 api/에서만 부른다', () => {
  const sources = import.meta.glob(['./**/*.{ts,tsx}', '!./**/*.test.{ts,tsx}'], {
    query: '?raw',
    import: 'default',
    eager: true,
  }) as Record<string, string>;

  expect(Object.keys(sources)).toContain('./api/request.ts');
  for (const [file, code] of Object.entries(sources)) {
    expect(code, file).not.toMatch(/dangerouslySetInnerHTML|innerHTML|insertAdjacentHTML/);
    if (!file.startsWith('./api/')) {
      expect(code, file).not.toMatch(/\bfetch\(|XMLHttpRequest/);
    }
  }
});
