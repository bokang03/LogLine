// LogLine API 명세서 생성기. 내용은 설계 문서 3장의 표에서 그대로 읽는다.
//   만들기: node docs/api/build.mjs          (HTML과 PDF 생성)
//   검사:   node docs/api/build.mjs --check  (표 형식과 결과물 확인)
import { readFileSync, writeFileSync, existsSync, statSync, mkdtempSync, rmSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { tmpdir } from 'node:os';
import path from 'node:path';

const here = path.dirname(fileURLToPath(import.meta.url));
const designFile = path.join(here, '../TASK-003/02-설계문서.md');
const htmlFile = path.join(here, 'LogLine-API-명세서.html');
const pdfFile = path.join(here, 'LogLine-API-명세서.pdf');

// 설계 표에는 이름이 없어 여기서만 붙인다. 주소가 바뀌면 검사가 실패한다.
const TITLES = {
  'GET /': '서비스 소개', 'GET /@{handle}': '블로그 첫 화면', 'GET /@{handle}/posts/{id}': '공개 글 보기', 'GET /p/{shareToken}': '링크 공유 글 보기',
  'GET /@{handle}/timeline/{slug}': '전체 공개 타임라인 보기', 'GET /t/{shareToken}': '링크 공유 타임라인 보기', 'GET /i/{imageKey}': '블로그 화면의 이미지',
  'GET /preview/{token}': '미리보기 화면', 'GET /terms': '이용약관', 'GET /privacy': '개인정보처리방침',
  'GET /oauth2/authorization/{provider}': '소셜 로그인 시작', 'GET /login/oauth2/code/{provider}': '소셜 로그인 결과 처리',
  'GET /api/session': '로그인 상태와 CSRF 토큰', 'DELETE /api/session': '로그아웃', 'POST /api/signup': '가입과 블로그 개설', 'GET /api/account': '내 계정', 'DELETE /api/account': '탈퇴',
  'GET /api/blog': '내 블로그 설정 보기', 'PUT /api/blog': '블로그 이름·소개·테마 변경',
  'GET /api/posts': '내 글 목록', 'POST /api/posts': '새 글 만들기', 'GET /api/posts/{id}': '내 글 상세', 'PUT /api/posts/{id}/draft': '임시저장', 'DELETE /api/posts/{id}/draft': '임시저장 버리기',
  'PUT /api/posts/{id}/publication': '발행', 'PUT /api/posts/{id}/visibility': '글 공개 범위 변경', 'POST /api/posts/{id}/share-link': '글 공유 링크 새로 만들기', 'POST /api/posts/{id}/previews': '미리보기 주소 발급',
  'PUT /api/posts/{id}/trash': '휴지통으로 이동', 'DELETE /api/posts/{id}/trash': '휴지통에서 복원', 'DELETE /api/posts/{id}': '글 영구 삭제', 'POST /api/images': '이미지 올리기', 'GET /api/images/{imageKey}': '내 이미지 보기',
  'GET /api/synonyms': '유의어 추천', 'GET /api/timeline-matches': '저장 전 미리보기', 'GET /api/timelines': '내 타임라인 목록', 'POST /api/timelines': '타임라인 만들기', 'GET /api/timelines/{id}': '내 타임라인 상세',
  'PUT /api/timelines/{id}': '타임라인 수정', 'DELETE /api/timelines/{id}': '타임라인 삭제', 'GET /api/timelines/{id}/entries': '타임라인의 글 카드', 'GET /api/timelines/{id}/exclusions': '제외한 글 목록',
  'PUT /api/timelines/{id}/exclusions/{postId}': '글 제외', 'DELETE /api/timelines/{id}/exclusions/{postId}': '글 제외 취소', 'PUT /api/timelines/{id}/visibility': '타임라인 공개 범위 변경', 'POST /api/timelines/{id}/share-link': '타임라인 공유 링크 새로 만들기',
  'GET /api/report-targets': '신고 대상 확인', 'POST /api/reports': '신고 접수',
  'GET /api/admin/reports': '신고 목록', 'GET /api/admin/reports/{id}': '신고 상세', 'POST /api/admin/reports/{id}/previews': '신고된 글 미리보기', 'PUT /api/admin/reports/{id}/decision': '신고 처리',
  'PUT /api/admin/posts/{id}/suspension': '글 중단 해제', 'PUT /api/admin/timelines/{id}/suspension': '타임라인 중단 해제', 'PUT /api/admin/blogs/{id}/suspension': '블로그 전체 중단·해제',
  'GET /api/blog/css': '내 CSS 보기', 'POST /api/blog/css/previews': 'CSS 미리보기 주소 발급', 'PUT /api/blog/css': 'CSS 저장', 'DELETE /api/blog/css': 'CSS 초기화',
  'GET /@{handle}/style/{version}.css': '적용된 CSS', 'GET /preview/{token}/style.css': '미리보기 CSS',
};
// 거의 모든 주소에 있어 표 대신 한 줄로 적는 오류
const COMMON = ['LOGIN_REQUIRED', 'CSRF_INVALID', 'BUSY'];

const design = readFileSync(designFile, 'utf8').replace(/\r\n/g, '\n');
const VERSION = design.match(/^# \[TASK-\d+\] \/ (v[\d.]+) /)?.[1];
const problems = [];
const cellsOf = line => line.split('|').slice(1, -1).map(s => s.trim());

function parse() {
  const start = design.indexOf('\n## 3. 화면과 URL 명세');
  const spec = design.slice(start, design.indexOf('\n## 4. ', start));
  return spec.split('\n### ').slice(1).map(part => {
    const [head, ...lines] = part.split('\n');
    const items = [], notes = [];
    let inApi = false;
    for (const line of lines) {
      if (line.startsWith('| 메서드·URL')) { inApi = true; continue; }
      if (!line.startsWith('|')) inApi = false;
      if (!inApi) { if (line.trim() !== '---') notes.push(line); continue; }
      if (/^\|\s*:?-/.test(line)) continue;
      const c = cellsOf(line);
      const m = c[0]?.match(/^`(GET|POST|PUT|PATCH|DELETE) ([^`]+)`$/);
      if (c.length !== 5 || !m) { problems.push(`표 형식 오류: ${line.slice(0, 80)}`); continue; }
      const errors = c[4].split(/, (?=\d{3} `)/).map(e => {
        const x = e.match(/^(\d{3}) `([A-Z_]+)`\((.+)\)$/);
        if (!x) problems.push(`${m[1]} ${m[2]}: 오류 형식 "${e}"`);
        return x ? x.slice(1) : [e, '?', ''];
      });
      items.push({ key: `${m[1]} ${m[2]}`, m: m[1], p: m[2], json: m[2].startsWith('/api/'), auth: c[1], req: c[2], ok: c[3], errors });
    }
    return { head, items, notes: notes.join('\n') };
  });
}
const sections = parse();
const all = sections.flatMap(s => s.items);

const esc = s => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
const fmt = s => esc(s).replace(/`([^`]+)`/g, '<code>$1</code>').replace(/\*\*(.+?)\*\*/g, '<b>$1</b>');
function md(text) {
  return text.trim().replace(/```\w*\n([\s\S]*?)\n```/g, (_, c) => '```' + c.replace(/\n\s*/g, ' ')).split(/\n{2,}/).filter(Boolean).map(b => {
    const l = b.split('\n');
    if (b.startsWith('```')) return `<p class="ep"><code>${esc(b.slice(3))}</code></p>`;
    if (l[0].startsWith('|')) return `<table class="params"><thead><tr>${cellsOf(l[0]).map(c => `<th>${fmt(c)}</th>`).join('')}</tr></thead><tbody>${l.slice(2).map(r => `<tr>${cellsOf(r).map(c => `<td>${fmt(c)}</td>`).join('')}</tr>`).join('')}</tbody></table>`;
    if (l[0].startsWith('- ')) return `<ul>${l.map(x => `<li>${fmt(x.slice(2))}</li>`).join('')}</ul>`;
    return `<p>${fmt(l.join(' '))}</p>`;
  }).join('');
}

function render() {
  const api = sections.filter(s => s.items.length);
  const toc = api.map(s => `<tbody><tr class="grp"><th colspan="5">${esc(s.head)}</th></tr>${s.items.map(x => { const i = all.indexOf(x) + 1; return `<tr><td class="num">${i}</td><td class="m">${x.m}</td><td><a href="#e${i}"><code>${esc(x.p)}</code></a></td><td>${TITLES[x.key] ?? ''}</td><td>${x.auth}</td></tr>`; }).join('')}</tbody>`).join('');
  const detail = api.map(s => `<section class="group"><h2>${esc(s.head)}</h2>${s.items.map(x => {
    const i = all.indexOf(x) + 1;
    const own = x.errors.filter(e => !COMMON.includes(e[1])), common = x.errors.filter(e => COMMON.includes(e[1]));
    return `<article id="e${i}"><h3><span class="no">${i}</span>${TITLES[x.key] ?? ''}<span class="auth">${x.auth}${x.json ? ' · JSON' : ''}</span></h3><p class="ep"><b>${x.m}</b> <code>${esc(x.p)}</code></p>
<p class="ok"><b>요청</b> ${fmt(x.req)}</p><p class="ok"><b>성공</b> ${fmt(x.ok)}</p>${own.length ? `<table class="errs"><thead><tr><th>상태</th><th>오류 코드</th><th>언제</th></tr></thead><tbody>${own.map(e => `<tr><td class="num">${e[0]}</td><td><code>${e[1]}</code></td><td>${fmt(e[2])}</td></tr>`).join('')}</tbody></table>` : ''}${common.length ? `<p class="note">공통 오류: ${common.map(e => `${e[0]} <code>${e[1]}</code>`).join(', ')}</p>` : ''}</article>`;
  }).join('')}${s.notes.trim() ? `<div class="detail"><h3>${esc(s.head.split(' ')[0])} 세부 규칙</h3>${md(s.notes)}</div>` : ''}</section>`).join('');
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
.ep{margin:4px 0 6px;padding:5px 10px;background:#eef3f1}.ep b{display:inline-block;min-width:56px;color:#1f5a4c}
.params th:nth-child(1){width:20%}.params th:nth-child(2):not(:last-child){width:16%}
.errs th:nth-child(1){width:9%}.errs th:nth-child(2){width:38%}
.ok b{margin-right:6px}.sep{margin:0 8px;color:#8b959e}.note{color:#3f4a53}
.prop{white-space:nowrap;font-size:.85em;color:#8a4b00;border:1px solid #c98a3c;border-radius:3px;padding:0 4px}
@media print{body{max-width:none;padding:0;font-size:9.5pt;line-height:1.5}h1{font-size:20pt}h2{font-size:14pt;margin-top:0}h3{font-size:11pt}.auth{font-size:9pt}.group h2{margin-top:9mm}.overview{margin-top:9mm;break-after:page}.toc{font-size:8.3pt}.toc td{padding-top:1.4px;padding-bottom:1.4px}.toc .grp th{padding-top:7px}*{print-color-adjust:exact;-webkit-print-color-adjust:exact}}

.detail{margin:0 0 22px;padding-top:8px;border-top:1px solid #1f5a4c}</style></head><body>
<h1>LogLine API 명세서</h1>
<p class="meta">블로그와 타임라인 · 설계 문서 ${VERSION} 기준 · 주소 ${all.length}개 · 아직 구현되지 않은 설계 명세</p>
<h2>공통 규칙</h2>
<table><thead><tr><th style="width:18%">구분</th><th style="width:34%">주소</th><th>용도</th></tr></thead><tbody>
<tr><td>블로그 주소</td><td><code>https://logline.kr</code></td><td>방문자가 글과 타임라인을 보는 곳. 로그인 쿠키와 스크립트가 없고 읽기만 됩니다.</td></tr>
<tr><td>작업 주소</td><td><code>https://app.logline.kr</code></td><td>React 화면과 <code>/api/</code> JSON API. 로그인, 글쓰기, 관리, 신고, 운영자</td></tr></tbody></table>
${md(sections.find(s => !s.items.length)?.notes ?? '')}
<table class="errs"><thead><tr><th>상태</th><th>공통 오류</th><th>언제</th></tr></thead><tbody>
<tr><td>401</td><td><code>LOGIN_REQUIRED</code></td><td>로그인하지 않음</td></tr>
<tr><td>403</td><td><code>CSRF_INVALID</code></td><td>CSRF 토큰이 없거나 다른 Origin에서 보냄</td></tr>
<tr><td>503</td><td><code>BUSY</code></td><td>같은 블로그의 다른 작업을 2초 넘게 기다림. 다시 시도</td></tr></tbody></table>
<p>절 번호는 설계 문서와 같습니다. 4장 이후의 번호는 설계 문서에서 찾아볼 수 있습니다.</p>
<div class="overview"><h2>전체 목록 (${all.length}개)</h2><table class="toc">${toc}</table></div>
${detail}${sections.filter(s => !s.items.length).slice(1).map(s => `<section class="group"><h2>${esc(s.head)}</h2>${md(s.notes)}</section>`).join('')}</body></html>`;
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
  const fail = [...problems];
  if (!VERSION) fail.push('설계 문서의 버전을 읽지 못함');
  if (!all.length) fail.push('설계 문서에서 주소를 찾지 못함');
  const keys = all.map(x => x.key);
  for (const k of keys) if (!TITLES[k]) fail.push(`이름 없는 주소: ${k}`);
  for (const k of Object.keys(TITLES)) if (!keys.includes(k)) fail.push(`설계 문서에 없는 주소: ${k}`);
  for (const k of new Set(keys)) if (keys.filter(x => x === k).length > 1) fail.push(`중복된 주소: ${k}`);
  for (const x of all) if (x.m !== 'GET' && !x.errors.some(e => e[1] === 'CSRF_INVALID')) fail.push(`${x.key}: CSRF_INVALID 누락`);
  // 설계 문서 안에 메서드와 함께 적힌 주소가 표에도 있는지 본다
  for (const [, m, p] of design.matchAll(/`(GET|POST|PUT|PATCH|DELETE) (\/[^`]*)`/g)) if (!keys.includes(`${m} ${p}`)) fail.push(`본문에는 있지만 3장 표에 없음: ${m} ${p}`);
  if (!existsSync(htmlFile) || readFileSync(htmlFile, 'utf8') !== render()) fail.push('HTML이 최신이 아님. 다시 만들어야 함');
  if (!existsSync(pdfFile) || readFileSync(pdfFile).subarray(0, 5).toString() !== '%PDF-') fail.push('PDF가 없거나 손상됨');
  else if (statSync(pdfFile).mtimeMs < statSync(htmlFile).mtimeMs) fail.push('PDF가 HTML보다 오래됨');
  if (fail.length) { console.error('실패\n- ' + fail.join('\n- ')); process.exit(1); }
  console.log(`통과: 설계 문서 ${VERSION}의 주소 ${all.length}개와 오류 ${all.reduce((n, x) => n + x.errors.length, 0)}건이 모두 들어 있고, HTML과 PDF가 최신입니다.`);
}

process.argv.includes('--check') ? check() : build();
