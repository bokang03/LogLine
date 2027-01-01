// 배포로 나중에 받을 파일이 없어지면 한 번만 새로고침한다(설계 6.6).
import { page } from './page';

const RELOADED = 'logline.reloaded';
let failed = false;

export function installPreloadErrorHandler(): () => void {
  const listener = (event: Event) => {
    if (canReload()) {
      event.preventDefault();
      page.reload();
    } else {
      // 다시 불러오지 않는다. import가 실패해 가장 바깥 오류 화면이 보인다.
      failed = true;
    }
  };
  window.addEventListener('vite:preloadError', listener);
  return () => window.removeEventListener('vite:preloadError', listener);
}

export function preloadFailed(): boolean {
  return failed;
}

function canReload(): boolean {
  try {
    if (sessionStorage.getItem(RELOADED)) {
      return false;
    }
    sessionStorage.setItem(RELOADED, '1');
    return true;
  } catch {
    // 기록할 수 없으면 반복될 수 있어 새로고침하지 않는다.
    return false;
  }
}
