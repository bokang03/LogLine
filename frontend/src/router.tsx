// 작업 주소의 화면 경로(설계 3.10). 기능 화면은 아직 "준비 중"이다.
import { Link, Navigate, type RouteObject } from 'react-router';
import { Frame } from './shared/Frame';
import { ScreenError } from './shared/ScreenError';

const SCREENS: [string, string][] = [
  ['login', '로그인'],
  ['signup', '가입'],
  ['posts', '내 글'],
  ['posts/new', '글쓰기'],
  ['posts/:id/edit', '글쓰기'],
  ['timelines', '타임라인'],
  ['timelines/new', '타임라인 만들기'],
  ['timelines/:id', '타임라인'],
  ['timelines/:id/edit', '타임라인 고치기'],
  ['blog/settings', '블로그 설정'],
  ['account', '계정'],
  ['reports/new', '신고'],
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
      ...SCREENS.map(([path, title]) => ({ path, element: <ComingSoon title={title} /> })),
      { path: '*', element: <NotFound /> },
    ],
  },
];
