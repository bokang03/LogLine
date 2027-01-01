// 조회를 기다리는 동안과 실패했을 때의 화면.
import type { UseQueryResult } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import type { ApiError } from '../api/request';
import { ErrorNotice } from './ErrorNotice';

export function Loading<T>({ query, children }: { query: UseQueryResult<T>; children: (data: T) => ReactNode }) {
  if (query.data !== undefined) {
    return <>{children(query.data)}</>;
  }
  if (query.error) {
    return <ErrorNotice error={query.error as ApiError} onRetry={() => void query.refetch()} />;
  }
  return <p role="status">{query.failureCount > 0 ? '다시 연결하고 있어요.' : '불러오는 중이에요.'}</p>;
}
