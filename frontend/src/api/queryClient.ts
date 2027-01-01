// 자동으로 다시 보내는 것은 조회의 503뿐이다(설계 4.6). 쓰기는 자동으로 다시 보내지 않는다.
import { MutationCache, QueryCache, QueryClient } from '@tanstack/react-query';
import { ApiError } from './request';

/** stayOnLoginRequired: 편집기처럼 내용을 지켜야 해서 로그인 화면으로 옮기지 않는 요청 */
export type LoginMeta = { stayOnLoginRequired?: boolean };

export function createQueryClient(onLoginRequired: () => void): QueryClient {
  const handle = (error: unknown, meta: LoginMeta | undefined) => {
    if (error instanceof ApiError && error.code === 'LOGIN_REQUIRED' && !meta?.stayOnLoginRequired) {
      onLoginRequired();
    }
  };
  return new QueryClient({
    queryCache: new QueryCache({ onError: (error, query) => handle(error, query.meta) }),
    mutationCache: new MutationCache({
      onError: (error, _variables, _context, mutation) => handle(error, mutation.meta),
    }),
    defaultOptions: {
      queries: {
        retry: (failureCount, error) =>
          failureCount < 2 && error instanceof ApiError && error.kind === 'api' && error.status === 503,
        retryDelay: (_attempt, error) =>
          ((error instanceof ApiError ? error.retryAfterSeconds : null) ?? 1) * 1000,
        refetchOnWindowFocus: false,
        // 기본값은 연결이 끊기면 요청을 멈춰 두었다가 나중에 보낸다. 바로 실패시켜 화면에 알린다.
        networkMode: 'always',
      },
      mutations: { retry: false, networkMode: 'always' },
    },
  });
}
