import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router';
import { request } from './request';
import type { Session } from './types';

export const SESSION = ['session'];

export function useSession() {
  return useQuery({ queryKey: SESSION, queryFn: () => request<Session>('/api/session'), staleTime: Infinity });
}

export function useLogout() {
  const client = useQueryClient();
  const navigate = useNavigate();
  return useMutation({
    mutationFn: () => request<void>('/api/session', { method: 'DELETE' }),
    onSuccess: async () => {
      // 앞 사람의 내용이 남지 않게 모두 버린다.
      client.clear();
      await navigate('/login');
    },
  });
}
