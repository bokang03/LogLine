// 작업 주소의 화면 경로(설계 3.10). 아직 만들지 않은 기능 화면은 "준비 중"이다.
import { Link, Navigate, type RouteObject } from 'react-router';
import { AccountScreen } from './features/account/AccountScreen';
import { LoginScreen } from './features/account/LoginScreen';
import { MemberOnly } from './features/account/MemberOnly';
import { SignupScreen } from './features/account/SignupScreen';
import { BlogSettingsScreen } from './features/blog/BlogSettingsScreen';
import { PostsScreen } from './features/post/PostsScreen';
import { Frame } from './shared/Frame';
import { ScreenError } from './shared/ScreenError';

const SCREENS: [string, string][] = [
  ['posts/new', '글쓰기'],
  ['posts/:id/edit', '글쓰기'],
  ['timelines', '타임라인'],
  ['timelines/new', '타임라인 만들기'],
  ['timelines/:id', '타임라인'],
  ['timelines/:id/edit', '타임라인 고치기'],
  ['admin/reports', '신고 처리'],
  ['admin/reports/:id', '신고 처리'],
];

function ComingSoon({ title }: { title: string }) {
  return (
    <>
      <h1>{title}</h1>
      <p>준비 중이에요.</p>
    </>
  );
}

function NotFound() {
  return (
    <>
      <h1>없는 화면이에요</h1>
      <p>
        <Link to="/posts">내 글로 가기</Link>
      </p>
    </>
  );
}

export const routes: RouteObject[] = [
  {
    path: '/',
    element: <Frame />,
    errorElement: <ScreenError />,
    children: [
      { index: true, element: <Navigate to="/posts" replace /> },
      { path: 'login', element: <LoginScreen /> },
      { path: 'signup', element: <SignupScreen /> },
      // 신고는 로그인하지 않아도 할 수 있다.
      { path: 'reports/new', element: <ComingSoon title="신고" /> },
      {
        element: <MemberOnly />,
        children: [
          { path: 'blog/settings', element: <BlogSettingsScreen /> },
          { path: 'account', element: <AccountScreen /> },
          { path: 'posts', element: <PostsScreen /> },
          ...SCREENS.map(([path, title]) => ({ path, element: <ComingSoon title={title} /> })),
        ],
      },
      { path: '*', element: <NotFound /> },
    ],
  },
];
