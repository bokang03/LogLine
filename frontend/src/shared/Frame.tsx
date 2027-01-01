// 모든 화면의 공통 틀. 새 버전이 나오면 글을 쓰는 중이 아닐 때 다음 이동에서 새로 읽는다.
import { useEffect, useRef, useSyncExternalStore } from 'react';
import { Link, Outlet, useLocation } from 'react-router';
import { ACCOUNT_CHANGED_MESSAGE, accountChanged, subscribeAccount } from '../api/request';
import { MemberMenu } from '../features/account/MemberMenu';
import { page } from './page';
import { hasUnsaved } from './unsaved';
import { newVersionAvailable, subscribeVersion } from './version';

export function Frame() {
  const location = useLocation();
  const changed = useSyncExternalStore(subscribeVersion, newVersionAvailable);
  const switched = useSyncExternalStore(subscribeAccount, accountChanged);
  const shown = useRef(location.key);

  useEffect(() => {
    const moved = shown.current !== location.key;
    shown.current = location.key;
    // 주소는 이미 바뀌었으므로 새로 읽으면 가려던 화면이 열린다.
    if (moved && newVersionAvailable() && !hasUnsaved()) {
      page.reload();
    }
  }, [location.key]);

  return (
    <>
      <header>
        <Link to="/posts">LogLine</Link>
        <MemberMenu />
      </header>
      {switched && (
        <p role="alert" className="account-changed">
          {ACCOUNT_CHANGED_MESSAGE}
        </p>
      )}
      {changed && hasUnsaved() && <p role="status">새 버전이 있어요. 저장한 뒤 새로고침해 주세요.</p>}
      <main>
        <Outlet />
      </main>
    </>
  );
}
