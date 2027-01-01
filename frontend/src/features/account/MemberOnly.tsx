// 회원의 화면. 회원이 아니면 로그인이나 가입 화면으로 보낸다. 권한은 서버가 따로 확인한다.
import { Navigate, Outlet } from 'react-router';
import { useSession } from '../../api/session';
import { Loading } from '../../shared/Loading';

export function MemberOnly() {
  return (
    <Loading query={useSession()}>
      {(session) =>
        session.state === 'MEMBER' ? (
          <Outlet />
        ) : (
          <Navigate to={session.state === 'SIGNUP' ? '/signup' : '/login'} replace />
        )
      }
    </Loading>
  );
}
