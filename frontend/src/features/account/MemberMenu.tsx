import { Link } from 'react-router';
import { useLogout, useSession } from '../../api/session';
import type { ApiError } from '../../api/request';
import { ErrorNotice } from '../../shared/ErrorNotice';

export function MemberMenu() {
  const session = useSession();
  const logout = useLogout();
  if (session.data?.state !== 'MEMBER') {
    return null;
  }
  return (
    <nav aria-label="내 메뉴">
      <Link to="/posts">내 글</Link>
      <Link to="/timelines">타임라인</Link>
      <Link to="/blog/settings">블로그 설정</Link>
      <Link to="/account">계정</Link>
      <button type="button" onClick={() => logout.mutate()} disabled={logout.isPending}>
        로그아웃
      </button>
      {logout.error && <ErrorNotice error={logout.error as ApiError} onRetry={() => logout.mutate()} />}
    </nav>
  );
}
