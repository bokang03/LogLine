// LogLine API 명세서 생성기
//   만들기: node docs/api/build.mjs          (HTML과 PDF 생성)
//   검사:   node docs/api/build.mjs --check  (설계 문서와 대조, 결과물 확인)
import { readFileSync, writeFileSync, existsSync, statSync, mkdtempSync, rmSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { tmpdir } from 'node:os';
import path from 'node:path';

const here = path.dirname(fileURLToPath(import.meta.url));
const designFile = path.join(here, '../TASK-001/02-설계문서.md');
const htmlFile = path.join(here, 'LogLine-API-명세서.html');
const pdfFile = path.join(here, 'LogLine-API-명세서.pdf');
const DESIGN_VERSION = 'v1.1';

// 설계 문서에 없어 PM이 제안한 코드
const PROPOSED = ['ALREADY_VERIFIED', 'THUMBNAIL_NOT_SUPPORTED', 'ALREADY_ACTIVE', 'ALREADY_RESOLVED', 'CSRF_INVALID'];

const blogId = ['id', '경로', '필수', '블로그 번호'];
const tlId = ['id', '경로', '필수', '타임라인 번호'];
const keywords = ['keywords[]', '본문', '필수', '1~20개, 각 1~20자. 영문·숫자만 있는 단어는 2자 이상. 첫 항목이 대표 키워드, 나머지는 유의어'];
const minScore = ['minScore', '본문', '필수', '`1` 넓게(화면 기본값) 또는 `3` 정확히'];
const title = ['title', '본문', '필수', '1~50자'];
const view = [
  ['sort', '쿼리', '선택', '`desc` 최신순, `asc` 과거순. 기본값 `desc` {제안}'],
  ['year', '쿼리', '선택', '작성 연도(KST)'],
  ['month', '쿼리', '선택', '작성 월(KST)'],
  ['cursor', '쿼리', '선택', '다음 50개를 볼 때 사용. 마지막 글의 작성 시각과 번호'],
];
const cursorErr = [422, 'INVALID_INPUT', '`cursor` 형식이 틀림'];
const notFound = [404, 'NOT_FOUND', '없거나 내 것이 아님'];
const reportBody = [
  ['email', '본문', '필수 {제안}', '254자 이하. 처리 90일 뒤 삭제'],
  ['reason', '본문', '필수', '10~1,000자'],
];

const groups = [
  { name: '계정', items: [
    { m: 'GET', p: '/', t: '첫 화면', a: '공개', ok: ['200 첫 화면', '303 `/timelines` (로그인한 회원)'] },
    { m: 'GET', p: '/oauth2/authorization/{provider}', t: '소셜 로그인 시작', a: '공개',
      q: [['provider', '경로', '필수', '`kakao` 또는 `google`']], ok: ['302 제공자 로그인 화면'] },
    { m: 'GET', p: '/login/oauth2/code/{provider}', t: '소셜 로그인 결과 처리', a: '공개',
      q: [['provider', '경로', '필수', '`kakao` 또는 `google`'], ['code', '쿼리', '필수', '제공자가 보낸 인가 코드'], ['state', '쿼리', '필수', '요청 위조 방지 값']],
      ok: ['303 `/timelines` (기존 회원)', '303 `/signup` (처음 온 사용자)'],
      e: [[303, 'LOGIN_FAILED', '제공자 장애나 지연. `/login?error=LOGIN_FAILED`로 이동']],
      n: '로그인 요청 범위는 `openid`뿐입니다. 이메일을 받지 않고 소셜 토큰도 저장하지 않습니다. 사용자가 동의를 취소하면 오류 코드 없이 `/login`으로 이동합니다.' },
    { m: 'GET', p: '/signup', t: '가입 화면', a: '가입 전', ok: ['200 닉네임·동의 입력 화면'] },
    { m: 'POST', p: '/signup', t: '가입', a: '가입 전',
      q: [['nickname', '본문', '필수', '1~20자'], ['terms', '본문', '필수', '이용약관 동의'], ['privacy', '본문', '필수', '개인정보 처리 동의'], ['age14', '본문', '필수', '만 14세 이상 확인']],
      ok: ['303 `/blogs/new`'], e: [[422, 'CONSENT_REQUIRED', '필수 동의 누락'], [422, 'INVALID_INPUT', '닉네임 형식 오류']],
      n: '가입이 끝나기 전에는 DB에 아무것도 저장하지 않습니다.' },
    { m: 'POST', p: '/logout', t: '로그아웃', a: '회원', ok: ['303 `/`'] },
    { m: 'GET', p: '/account', t: '계정과 동의 내역', a: '회원', ok: ['200 계정 화면'] },
    { m: 'POST', p: '/account/delete', t: '탈퇴', a: '회원', q: [['confirm', '본문', '필수', '`탈퇴`를 그대로 입력']],
      ok: ['303 `/` (세션 폐기)'], e: [[422, 'CONFIRM_REQUIRED', '확인 문구 불일치'], [503, 'BUSY', '아직 삭제되지 않음. 다시 시도']],
      n: '블로그, 글, 타임라인, 제외 목록, 동의 이력을 즉시 영구 삭제합니다. 신고 기록과 차단한 글 주소는 남습니다.' },
    { m: 'GET', p: '/terms', t: '이용약관', a: '공개', ok: ['200 약관 화면'] },
    { m: 'GET', p: '/privacy', t: '개인정보처리방침', a: '공개', ok: ['200 방침 화면'] },
  ]},
  { name: '블로그', items: [
    { m: 'GET', p: '/blogs', t: '내 블로그 목록', a: '회원', ok: ['200 목록, 마지막 수집 시각, 수집 오류'] },
    { m: 'GET', p: '/blogs/new', t: '블로그 등록 화면', a: '회원', ok: ['200 등록 화면'] },
    { m: 'POST', p: '/blogs', t: '블로그 등록과 인증 코드 발급', a: '회원',
      q: [['platform', '본문', '필수', '`NAVER`, `TISTORY`, `VELOG`'], ['address', '본문', '필수', '블로그 주소 또는 아이디. 받는 형태는 아래 참고'], ['metadataConsent', '본문', '필수', '제목·요약·링크 표시 동의'], ['thumbnailConsent', '본문', '선택', '대표 이미지 표시 동의. 티스토리·벨로그만']],
      ok: ['303 `/blogs/{id}`'],
      e: [[409, 'BLOG_ALREADY_ADDED', '내가 이미 등록한 블로그'], [409, 'BLOG_ALREADY_OWNED', '다른 계정이 인증한 블로그'], [409, 'LIMIT_EXCEEDED', '블로그 5개 초과'], [422, 'INVALID_BLOG_ADDRESS', '지원하지 않는 주소'], [422, 'CONSENT_REQUIRED', '메타데이터 표시 동의 누락'], [429, 'TOO_MANY_REQUESTS', '코드 발급이 24시간에 10회 초과']],
      n: '네이버는 `blog.naver.com/{id}`와 `m.blog.naver.com/{id}`, 티스토리는 `{id}.tistory.com`, 벨로그는 `velog.io/@{id}`를 받습니다. 세 곳 모두 아이디만 써도 됩니다. 티스토리 개인 도메인은 지원하지 않습니다.' },
    { m: 'GET', p: '/blogs/{id}', t: '블로그 상세', a: '주인', q: [blogId], ok: ['200 인증 코드와 안내, 또는 연동 상태'], e: [notFound] },
    { m: 'POST', p: '/blogs/{id}/verify', t: '소유권 확인', a: '주인', q: [blogId], ok: ['200 인증 완료 조각. 첫 글도 함께 저장'],
      e: [notFound, [409, 'BLOG_ALREADY_OWNED', '다른 계정이 먼저 인증함'], [409, 'ALREADY_PROCESSING', '같은 블로그를 처리하는 중'], [410, 'CODE_EXPIRED', '발급 후 72시간 지남'], [422, 'CODE_NOT_FOUND', 'RSS에서 코드를 찾지 못함'], [422, 'BLOG_NOT_FOUND', '블로그가 없거나 RSS 비공개'], [422, 'UNSUPPORTED_DOMAIN', '개인 도메인 블로그'], [429, 'TOO_MANY_REQUESTS', '60초 안에 재확인, 1시간 30회 초과, 또는 플랫폼이 429로 응답'], [502, 'FEED_FORBIDDEN', '블로그가 요청을 거부(403)'], [502, 'FEED_INVALID', 'RSS를 읽을 수 없거나 5MB 초과'], [502, 'FEED_UNAVAILABLE', '플랫폼 서버 오류'], [503, 'PLATFORM_PAUSED', '플랫폼 요청을 잠시 중단한 상태'], [503, 'BUSY', '요청 순서를 5초 넘게 기다림'], [504, 'FEED_TIMEOUT', '블로그 응답이 10초를 넘음']],
      n: '블로그 소개글이나 최신 글의 맨 앞에 `logline-`으로 시작하는 코드를 넣은 뒤 호출합니다. 최신 글 5개까지 확인합니다.' },
    { m: 'POST', p: '/blogs/{id}/code', t: '인증 코드 재발급', a: '주인', q: [blogId], ok: ['200 새 코드. 이전 코드는 즉시 무효'],
      e: [notFound, [409, 'ALREADY_VERIFIED', '이미 인증된 블로그'], [429, 'TOO_MANY_REQUESTS', '발급이 24시간에 10회 초과']] },
    { m: 'POST', p: '/blogs/{id}/thumbnail-consent', t: '썸네일 동의·철회', a: '주인', q: [blogId, ['agreed', '본문', '필수', '`true` 동의, `false` 철회']],
      ok: ['200 변경 결과'], e: [notFound, [422, 'THUMBNAIL_NOT_SUPPORTED', '네이버 블로그'], [503, 'BUSY', '처리되지 않음. 다시 시도']],
      n: '철회하면 저장된 썸네일 주소를 즉시 지웁니다. 다시 동의해도 RSS에 남아 있는 글에만 썸네일이 돌아옵니다.' },
    { m: 'POST', p: '/blogs/{id}/resume', t: '멈춘 수집 다시 시작', a: '주인', q: [blogId], ok: ['200 수집 재개'],
      e: [notFound, [409, 'ALREADY_ACTIVE', '이미 수집 중'], [429, 'TOO_MANY_REQUESTS', '24시간에 1회 초과']], n: '14회 연속 실패해 수집이 멈춘 블로그에 사용합니다.' },
    { m: 'POST', p: '/blogs/{id}/delete', t: '연동 해제', a: '주인', q: [blogId], ok: ['303 `/blogs`'], e: [notFound, [503, 'BUSY', '아직 삭제되지 않음. 다시 시도']],
      n: '그 블로그의 글과 동의 이력을 즉시 영구 삭제합니다. 타임라인 설정은 남습니다.' },
  ]},
  { name: '타임라인과 공유', items: [
    { m: 'GET', p: '/timelines', t: '내 타임라인 목록', a: '회원', ok: ['200 목록'] },
    { m: 'GET', p: '/timelines/new', t: '타임라인 만들기 화면', a: '회원', ok: ['200 입력 화면'] },
    { m: 'GET', p: '/synonyms', t: '유의어 추천', a: '회원', q: [['keyword', '쿼리', '필수', '대표 키워드. 예: `여행`']], ok: ['200 유의어 체크박스 조각. 사전에 없으면 빈 목록과 직접 추가 안내'] },
    { m: 'POST', p: '/timelines/preview', t: '저장 전 미리보기', a: '회원', q: [keywords, minScore], ok: ['200 일치하는 글 수와 최신 5건'], e: [[422, 'INVALID_INPUT', '입력 형식 오류']] },
    { m: 'POST', p: '/timelines', t: '타임라인 만들기', a: '회원', q: [title, keywords, minScore], ok: ['303 `/timelines/{id}`'],
      e: [[409, 'LIMIT_EXCEEDED', '타임라인 20개 초과'], [422, 'INVALID_INPUT', '입력 형식 오류']], n: '처음에는 항상 비공개입니다.' },
    { m: 'GET', p: '/timelines/{id}', t: '타임라인 보기', a: '주인', q: [tlId, ...view], ok: ['200 연도·월별 카드. 한 번에 50개'], e: [notFound, cursorErr] },
    { m: 'POST', p: '/timelines/{id}', t: '타임라인 수정', a: '주인', q: [tlId, title, keywords, minScore], ok: ['303 `/timelines/{id}`'], e: [notFound, [422, 'INVALID_INPUT', '입력 형식 오류']] },
    { m: 'POST', p: '/timelines/{id}/delete', t: '타임라인 삭제', a: '주인', q: [tlId], ok: ['303 `/timelines`'], e: [notFound], n: '글은 지우지 않습니다.' },
    { m: 'POST', p: '/timelines/{id}/exclusions', t: '글 제외·복구', a: '주인', q: [tlId, ['postId', '본문', '필수', '글 번호'], ['excluded', '본문', '필수', '`true` 제외, `false` 복구']],
      ok: ['200 카드 조각'], e: [notFound], n: '같은 요청을 반복해도 결과가 같습니다.' },
    { m: 'POST', p: '/timelines/{id}/visibility', t: '공개 범위 변경', a: '주인',
      q: [tlId, ['visibility', '본문', '필수', '`PRIVATE` 비공개, `UNLISTED` 링크 공개, `PUBLIC` 전체 공개'], ['handle', '본문', '조건부', '처음 전체 공개할 때 필수. 영문 소문자·숫자·`_` 3~20자. 정한 뒤 변경 불가'], ['slug', '본문', '조건부', '전체 공개일 때 필수. 영문 소문자·숫자·`-` 1~50자. `-`로 시작하거나 끝날 수 없음']],
      ok: ['200 공유 주소'], e: [notFound, [409, 'SHARING_BLOCKED', '권리침해 신고가 인정된 타임라인'], [409, 'HANDLE_TAKEN', '이미 쓰는 아이디'], [409, 'SLUG_TAKEN', '내 다른 타임라인이 쓰는 이름'], [422, 'INVALID_INPUT', '입력 형식 오류']],
      n: '공개 범위를 바꿀 때마다 링크 공개 주소가 새로 만들어지고, 예전 주소는 다시 열리지 않습니다.' },
    { m: 'GET', p: '/s/{shareToken}', t: '링크로 공유된 타임라인', a: '공개', q: [['shareToken', '경로', '필수', '추측할 수 없는 22자'], ...view],
      ok: ['200 공유 화면. 검색 엔진 수집 금지'], e: [[404, 'NOT_FOUND', '없거나 비공개로 바뀐 주소'], cursorErr], n: '제외한 글과 신고로 차단된 글은 보이지 않습니다.' },
    { m: 'GET', p: '/@{handle}/{slug}', t: '전체 공개 타임라인', a: '공개', q: [['handle', '경로', '필수', '사용자 아이디'], ['slug', '경로', '필수', '타임라인 이름. 예: `travel`'], ...view],
      ok: ['200 공유 화면'], e: [[404, 'NOT_FOUND', '없거나 전체 공개가 아님'], cursorErr], n: '제외한 글과 신고로 차단된 글은 보이지 않습니다.' },
  ]},
  { name: '신고와 운영자', items: [
    { m: 'GET', p: '/s/{shareToken}/reports', t: '글·타임라인 신고 화면', a: '공개', q: [['shareToken', '경로', '필수', '공유 화면의 22자'], ['postId', '쿼리', '선택', '없으면 타임라인 신고']], ok: ['200 신고 양식'], e: [[404, 'NOT_FOUND', '없는 공유 화면']] },
    { m: 'POST', p: '/s/{shareToken}/reports', t: '글·타임라인 신고 접수', a: '공개', q: [['shareToken', '경로', '필수', '공유 화면의 22자'], ['postId', '본문', '선택', '없으면 타임라인 신고. 공유 화면에 보이는 글만 가능'], ...reportBody],
      ok: ['201 접수 번호'], e: [[404, 'NOT_FOUND', '없는 공유 화면이거나 보이지 않는 글'], [422, 'INVALID_INPUT', '입력 형식 오류'], [429, 'TOO_MANY_REQUESTS', 'IP마다 1시간에 5회 초과']],
      n: '글 신고는 접수 즉시 그 글을 공유 화면에서 숨깁니다. 운영자가 한 번 기각한 글은 자동으로 숨기지 않습니다. 타임라인 신고는 운영자가 확인한 뒤 처리합니다.' },
    { m: 'GET', p: '/blogs/ownership-reports', t: '블로그 소유권 신고 화면', a: '회원', ok: ['200 신고 양식'] },
    { m: 'POST', p: '/blogs/ownership-reports', t: '블로그 소유권 신고 접수', a: '회원', q: [['platform', '본문', '필수', '`NAVER`, `TISTORY`, `VELOG`'], ['address', '본문', '필수', '내 블로그 주소 또는 아이디'], ...reportBody],
      ok: ['201 접수 번호'], e: [[422, 'INVALID_INPUT', '입력 형식 오류'], [429, 'TOO_MANY_REQUESTS', '신고 횟수 초과']], n: '인정되면 기존 연동을 해제합니다. 신고한 사람은 새로 인증해야 합니다.' },
    { m: 'GET', p: '/admin/reports', t: '신고 목록', a: '운영자', q: [['status', '쿼리', '선택', '`RECEIVED` 접수, `UPHELD` 인정, `REJECTED` 기각']], ok: ['200 신고 목록'], e: [[404, 'NOT_FOUND', '운영자가 아님']] },
    { m: 'POST', p: '/admin/reports/{id}/resolve', t: '신고 처리', a: '운영자', q: [['id', '경로', '필수', '신고 번호'], ['decision', '본문', '필수', '`UPHELD` 인정, `REJECTED` 기각']],
      ok: ['200 처리 결과'], e: [[404, 'NOT_FOUND', '없는 신고이거나 운영자가 아님'], [409, 'ALREADY_RESOLVED', '이미 처리된 신고']],
      n: '타임라인 신고를 인정하면 비공개로 바꾸고 다시 공유하지 못하게 합니다. 글 신고를 기각하면 다시 보이게 합니다. 같은 글에 인정됐거나 처리 전인 다른 신고가 있으면 계속 숨깁니다.' },
    { m: 'POST', p: '/admin/timelines/{id}/unblock-sharing', t: '공유 차단 해제', a: '운영자', q: [tlId, ['reason', '본문', '필수', '10~500자. 로그에 남김']],
      ok: ['200 해제됨. 이미 풀려 있어도 같음'], e: [[404, 'NOT_FOUND', '없는 타임라인이거나 운영자가 아님'], [422, 'INVALID_INPUT', '사유 길이 오류']], n: '타임라인은 비공개로 남습니다. 주인이 직접 다시 공유해야 합니다.' },
  ]},
];
const all = groups.flatMap(g => g.items);

const esc = s => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
const fmt = s => esc(s).replace(/`([^`]+)`/g, '<code>$1</code>').replace(/\{제안\}/g, '<span class="prop">제안</span>');
const codeCell = c => `<code>${c}</code>${PROPOSED.includes(c) ? ' <span class="prop">제안</span>' : ''}`;
const anchor = i => `e${i + 1}`;

function render() {
  let n = 0;
  const toc = groups.map(g => {
    const rows = g.items.map(x => { const i = all.indexOf(x); return `<tr><td class="num">${i + 1}</td><td class="m">${x.m}</td><td><a href="#${anchor(i)}"><code>${esc(x.p)}</code></a></td><td>${x.t}</td><td>${x.a}</td></tr>`; }).join('');
    return `<tbody><tr class="grp"><th colspan="5">${g.name}</th></tr>${rows}</tbody>`;
  }).join('');
  const detail = groups.map((g, gi) => `<section class="group"><h2>${gi + 3}. ${g.name}</h2>` + g.items.map(x => {
    const i = n++;
    const q = x.q ? `<table class="params"><thead><tr><th>이름</th><th>위치</th><th>필수</th><th>규칙</th></tr></thead><tbody>${x.q.map(r => `<tr><td><code>${esc(r[0])}</code></td><td>${r[1]}</td><td>${fmt(r[2])}</td><td>${fmt(r[3])}</td></tr>`).join('')}</tbody></table>` : '';
    const e = x.e ? `<table class="errs"><thead><tr><th>상태</th><th>오류 코드</th><th>언제</th></tr></thead><tbody>${x.e.map(r => `<tr><td class="num">${r[0]}</td><td>${codeCell(r[1])}</td><td>${fmt(r[2])}</td></tr>`).join('')}</tbody></table>` : '';
    return `<article id="${anchor(i)}"${(x.e?.length ?? 0) > 9 ? ' class="long"' : ''}><h3><span class="no">${i + 1}</span>${x.t}<span class="auth">${x.a}</span></h3><p class="ep"><b>${x.m}</b> <code>${esc(x.p)}</code></p>${q}<p class="ok"><b>성공</b> ${x.ok.map(fmt).join('<span class="sep">/</span>')}</p>${e}${x.n ? `<p class="note">${fmt(x.n)}</p>` : ''}</article>`;
  }).join('') + '</section>').join('');

  return `<!doctype html><html lang="ko"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>LogLine API 명세서</title><style>
@page{size:A4;margin:17mm 16mm 18mm;@bottom-left{content:"LogLine API 명세서";font:8pt "Malgun Gothic",sans-serif;color:#66707a}@bottom-right{content:counter(page) " / " counter(pages);font:8pt "Malgun Gothic",sans-serif;color:#66707a}}
*{box-sizing:border-box}
body{margin:0 auto;max-width:820px;padding:24px 16px;background:#fff;color:#1c2329;font:14px/1.6 "Malgun Gothic","Apple SD Gothic Neo",sans-serif;word-break:keep-all;overflow-wrap:break-word}
code{font-family:Consolas,"Malgun Gothic",monospace;font-size:.95em;overflow-wrap:anywhere}
h1{font-size:26px;line-height:1.3;margin:0 0 4px}h2{font-size:19px;margin:32px 0 12px;padding-bottom:6px;border-bottom:2px solid #1f5a4c;break-after:avoid}h3{font-size:15px;margin:0;break-after:avoid}
p{margin:8px 0}ul{margin:8px 0;padding-left:20px}li{margin:3px 0}a{color:inherit;text-decoration:none}
.meta{color:#56616b;margin:0 0 20px}
table{width:100%;border-collapse:collapse;margin:8px 0;font-size:.92em}th,td{text-align:left;vertical-align:top;padding:4px 8px 4px 0;border-bottom:1px solid #dde2e6}th{color:#56616b;font-weight:600}tr{break-inside:avoid}thead{display:table-header-group}
.num{font-variant-numeric:tabular-nums}.m{font-weight:700}
.toc td:nth-child(1){width:32px}.toc td:nth-child(2){width:52px}.toc td:nth-child(5){width:64px}.toc .grp th{padding-top:12px;color:#1f5a4c;font-size:1.05em;break-after:avoid}
article{margin:0 0 22px;break-inside:avoid}article.long{break-inside:auto}
.no{display:inline-block;min-width:28px;color:#1f5a4c}.auth{float:right;font-size:12px;font-weight:400;color:#56616b}
.ep{margin:4px 0 6px;padding:5px 10px;background:#eef3f1}.ep b{display:inline-block;min-width:44px;color:#1f5a4c}
.params th:nth-child(1){width:23%}.params th:nth-child(2){width:9%}.params th:nth-child(3){width:15%}
.errs th:nth-child(1){width:9%}.errs th:nth-child(2){width:38%}
.ok b{margin-right:6px}.sep{margin:0 8px;color:#8b959e}.note{color:#3f4a53}
.prop{white-space:nowrap;font-size:.85em;color:#8a4b00;border:1px solid #c98a3c;border-radius:3px;padding:0 4px}
@media print{body{max-width:none;padding:0;font-size:9.5pt;line-height:1.5}h1{font-size:20pt}h2{font-size:14pt;margin-top:0}h3{font-size:11pt}.auth{font-size:9pt}.group h2{margin-top:9mm}.overview{break-before:page;break-after:page}.toc{font-size:8.3pt}.toc td{padding-top:1.4px;padding-bottom:1.4px}.toc .grp th{padding-top:7px}*{print-color-adjust:exact;-webkit-print-color-adjust:exact}}
</style></head><body>
<h1>LogLine API 명세서</h1>
<p class="meta">1단계 MVP · 설계 문서 ${DESIGN_VERSION} 기준 · 2027-01-01 · 아직 구현되지 않은 설계 명세</p>
<h2>1. 공통 규칙</h2>
<ul>
<li><b>응답은 JSON이 아니라 HTML입니다.</b> 서버가 화면을 직접 만드는 구조라 별도 JSON API가 없습니다. HTMX 요청(<code>HX-Request: true</code>)에는 화면 조각을, 일반 요청에는 전체 화면이나 303 이동을 보냅니다.</li>
<li><b>로그인은 세션 쿠키로 확인합니다.</b> 로그인이 필요한 주소를 로그인 없이 열면 로그인 화면으로 이동합니다.</li>
<li><b>모든 POST 요청에는 CSRF 토큰이 필요합니다.</b> 없거나 틀리면 403 ${codeCell('CSRF_INVALID')}입니다.</li>
<li><b>남의 자원은 404로 답합니다.</b> 있는지 없는지도 알려 주지 않습니다.</li>
<li><b>본문은 폼 형식</b>으로 보냅니다. 이름에 <code>[]</code>가 붙은 값은 여러 번 보낼 수 있습니다.</li>
<li><b>오류 화면에는 안내 문구, 오류 코드, 추적 ID가 있습니다.</b> 추적 ID는 <code>X-Trace-Id</code> 응답 헤더에도 있습니다.</li>
<li><b>429 응답</b>은 다시 시도할 수 있을 때까지 남은 시간을 알려 줍니다.</li>
</ul>
<table><thead><tr><th style="width:16%">권한</th><th>호출할 수 있는 사람</th></tr></thead><tbody>
<tr><td>공개</td><td>누구나</td></tr><tr><td>가입 전</td><td>소셜 로그인은 했지만 아직 가입하지 않은 사람</td></tr><tr><td>회원</td><td>로그인한 사용자</td></tr><tr><td>주인</td><td>그 블로그나 타임라인을 만든 회원</td></tr><tr><td>운영자</td><td>서버 설정 <code>logline.admin-accounts</code>에 등록된 계정</td></tr></tbody></table>
<p>아래 오류는 어느 주소에서나 나올 수 있어 개별 항목에 적지 않았습니다.</p>
<table class="errs"><thead><tr><th>상태</th><th>오류 코드</th><th>언제</th></tr></thead><tbody>
<tr><td>500</td><td><code>INTERNAL_ERROR</code></td><td>예상하지 못한 오류. 변경 내용은 저장되지 않음</td></tr>
<tr><td>503</td><td><code>SERVICE_UNAVAILABLE</code></td><td>DB에 연결할 수 없음. <code>Retry-After: 30</code></td></tr></tbody></table>
<p><span class="prop">제안</span> 표시는 설계 문서에 값이 없어 PM이 제안한 항목입니다. 설계를 최종 승인할 때 확정합니다.</p>
<div class="overview"><h2>2. 전체 목록 (${all.length}개)</h2><table class="toc">${toc}</table></div>
${detail}</body></html>`;
}

function build() {
  writeFileSync(htmlFile, render(), 'utf8');
  const browser = ['C:/Program Files/Google/Chrome/Application/chrome.exe', 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe'].find(existsSync);
  if (!browser) throw new Error('Chrome이나 Edge를 찾지 못해 PDF를 만들 수 없습니다. HTML은 만들었습니다.');
  const profile = mkdtempSync(path.join(tmpdir(), 'logline-pdf-'));
  try {
    execFileSync(browser, ['--headless=new', '--disable-gpu', '--no-first-run', `--user-data-dir=${profile}`, '--no-pdf-header-footer', `--print-to-pdf=${pdfFile}`, pathToFileURL(htmlFile).href], { stdio: 'ignore', timeout: 60000 });
  } finally { try { rmSync(profile, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 }); } catch { /* 임시 폴더는 남아도 됨 */ } }
  console.log(`생성: ${htmlFile}\n생성: ${pdfFile}`);
}

function check() {
  const fail = [];
  const design = readFileSync(designFile, 'utf8');
  if (!design.startsWith(`# [TASK-001] / ${DESIGN_VERSION} `)) fail.push(`설계 문서 버전이 ${DESIGN_VERSION}이 아님`);
  const spec = design.slice(design.indexOf('## 3. 화면과 URL 명세'), design.indexOf('## 4. 플랫폼별'));
  // 설계 표의 첫 칸에서 메서드와 주소를 뽑는다
  const want = new Set();
  for (const line of spec.split('\n')) {
    const first = line.replace(/\\\|/g, '¦').split('|')[1] ?? '';
    for (const [, ms, p] of first.matchAll(/`((?:GET|POST)(?:·POST)?) ([^`]+)`/g))
      for (const m of ms.split('·')) want.add(`${m} ${p.replace('{kakao¦google}', '{provider}')}`);
  }
  const have = new Set(all.map(x => `${x.m} ${x.p}`));
  for (const x of want) if (!have.has(x)) fail.push(`명세서에 없음: ${x}`);
  for (const x of have) if (!want.has(x)) fail.push(`설계 문서에 없음: ${x}`);
  // 설계 표의 오류 칸에 적힌 코드가 해당 항목에 모두 있는지 본다
  for (const line of spec.split('\n')) {
    const cells = line.replace(/\\\|/g, '¦').split('|');
    const mt = cells[1]?.match(/`(?:GET·)?(GET|POST) ([^`]+)`/);
    if (!mt || !cells[5]) continue;
    const item = all.find(x => x.m === mt[1] && x.p === mt[2].replace('{kakao¦google}', '{provider}'));
    for (const [, c] of cells[5].matchAll(/`([A-Z][A-Z_]{3,})`/g))
      if (c !== 'ACTIVE' /* 수집 상태값 */ && item && !item.e?.some(r => r[1] === c)) fail.push(`${mt[1]} ${mt[2]}: 오류 코드 ${c} 누락`);
  }
  for (const c of new Set(all.flatMap(x => (x.e ?? []).map(r => r[1]))))
    if (!PROPOSED.includes(c) && !design.includes(c)) fail.push(`설계 문서에 없는 오류 코드: ${c}`);
  for (const c of PROPOSED) if (design.includes(c)) fail.push(`${c}는 설계 문서에 반영됐으므로 제안 표시를 지워야 함`);
  if (!existsSync(htmlFile) || readFileSync(htmlFile, 'utf8') !== render()) fail.push('HTML이 최신이 아님. 다시 만들어야 함');
  if (!existsSync(pdfFile) || readFileSync(pdfFile).subarray(0, 5).toString() !== '%PDF-') fail.push('PDF가 없거나 손상됨');
  else if (statSync(pdfFile).mtimeMs < statSync(htmlFile).mtimeMs) fail.push('PDF가 HTML보다 오래됨');
  if (fail.length) { console.error('실패\n- ' + fail.join('\n- ')); process.exit(1); }
  console.log(`통과: 주소 ${want.size}개와 오류 코드가 설계 문서 ${DESIGN_VERSION}과 일치하고, HTML과 PDF가 최신입니다.`);
}

process.argv.includes('--check') ? check() : build();
