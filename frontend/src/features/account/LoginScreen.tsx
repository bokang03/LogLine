// 소셜 로그인은 화면 이동이라 링크로 시작한다.
import { Navigate, useSearchParams } from 'react-router';
import { useSession } from '../../api/session';

export function LoginScreen() {
  const session = useSession();
  const [query] = useSearchParams();
  if (session.data?.state === 'MEMBER') {
    return <Navigate to="/posts" replace />;
  }
  if (session.data?.state === 'SIGNUP') {
    return <Navigate to="/signup" replace />;
  }
  return (
    <>
      <h1>로그인</h1>
      {query.get('error') === 'LOGIN_FAILED' && <p role="alert">지금 로그인할 수 없어요.</p>}
      {query.get('error') === 'CANCELLED' && <p role="status">로그인을 취소했어요.</p>}
      <p>
        <a href="/oauth2/authorization/kakao">카카오로 로그인</a>
      </p>
      <p>
        <a href="/oauth2/authorization/google">구글로 로그인</a>
      </p>
    </>
  );
}
