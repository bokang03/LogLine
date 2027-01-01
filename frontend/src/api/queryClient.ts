// 자동으로 다시 보내는 것은 조회의 503과 JSON이 아닌 502·503·504뿐이다(설계 4.6).
// 쓰기는 자동으로 다시 보내지 않는다.
import { MutationCache, QueryCache, QueryClient } from '@tanstack/react-query';
import { ApiError } from './request';

/** stayOnLoginRequired: 편집기처럼 내용을 지켜야 해서 로그인 화면으로 옮기지 않는 요청 */
export type LoginMeta = { stayOnLoginRequired?: boolean };

/** 이보다 오래 기다려야 하면 자동으로 다시 보내지 않고 오류와 버튼을 보여준다. */
const MAX_RETRY_AFTER_SECONDS = 30;

function worthRetrying(error: unknown): boolean {
  if (!(error instanceof ApiError) || (error.retryAfterSeconds ?? 0) > MAX_RETRY_AFTER_SECONDS) {
    return false;
  }
  return (
    (error.kind === 'api' && error.status === 503) ||
    (error.kind === 'invalid' && [502, 503, 504].includes(error.status ?? 0))
  );
}

export function createQueryClient(onLoginRequired: () => void): QueryClient {
  const handle = (error: unknown, meta: LoginMeta | undefined) => {
    if (error instanceof ApiError && error.code === 'LOGIN_REQUIRED' && !meta?.stayOnLoginRequired) {
      // 남아 있는 회원 상태를 버려야 로그인 화면이 다시 내 글로 보내지 않는다.
      client.removeQueries({ queryKey: ['session'] });
      onLoginRequired();
    }
  };
  const client: QueryClient = new QueryClient({
    queryCache: new QueryCache({ onError: (error, query) => handle(error, query.meta) }),
    mutationCache: new MutationCache({
      onError: (error, _variables, _context, mutation) => handle(error, mutation.meta),
    }),
    defaultOptions: {
      queries: {
        retry: (failureCount, error) => failureCount < 2 && worthRetrying(error),
        retryDelay: (_attempt, error) =>
          ((error instanceof ApiError ? error.retryAfterSeconds : null) ?? 1) * 1000,
        refetchOnWindowFocus: false,
        // 기본값은 연결이 끊기면 요청을 멈춰 두었다가 나중에 보낸다. 바로 실패시켜 화면에 알린다.
        networkMode: 'always',
      },
      mutations: { retry: false, networkMode: 'always' },
    },
  });
  return client;
}
