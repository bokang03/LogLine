// 가장 바깥 오류 화면. 오류의 내용, 파일 주소, 스택은 보여주지 않는다(설계 4.6).
import { page } from './page';
import { preloadFailed } from './preloadError';

export function ScreenError() {
  return (
    <main>
      <h1>LogLine</h1>
      <p role="alert">{preloadFailed() ? '화면을 불러오지 못했어요.' : '화면에 문제가 생겼어요.'}</p>
      <button type="button" onClick={() => page.reload()}>
        새로고침
      </button>
    </main>
  );
}
