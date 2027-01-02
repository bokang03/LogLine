// 내 글과 휴지통(설계 3.10). 글쓰기와 고치기 링크는 편집기를 만들 때(8번 작업) 넣는다.
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { request, type ApiError } from '../../api/request';
import type { PostDetail, PostItem, PostPage, ShareState, Visibility } from '../../api/types';
import { ErrorNotice } from '../../shared/ErrorNotice';

const POSTS = ['posts'];

const FILTERS = [
  ['all', '전체'],
  ['draft', '임시저장'],
  ['published', '발행'],
  ['trash', '휴지통'],
] as const;

const VISIBILITIES: [Visibility, string][] = [
  ['PUBLIC', '전체 공개'],
  ['UNLISTED', '링크 공유'],
  ['PRIVATE', '비공개'],
];

const day = (time: string) => new Date(time).toLocaleDateString('ko-KR', { timeZone: 'Asia/Seoul' });
const named = (post: PostItem) => post.title || '제목 없음';

export function PostsScreen() {
  const [params] = useSearchParams();
  const filter = FILTERS.find(([value]) => value === params.get('filter'))?.[0] ?? 'all';
  const query = useInfiniteQuery({
    queryKey: [...POSTS, filter],
    queryFn: ({ pageParam }) =>
      request<PostPage>(`/api/posts?filter=${filter}${pageParam ? `&cursor=${encodeURIComponent(pageParam)}` : ''}`),
    initialPageParam: '',
    getNextPageParam: (page) => page.nextCursor ?? undefined,
  });

  // 더 읽는 사이에 글이 지워지거나 순서가 바뀌어도 같은 글이 두 번 보이지 않게 한다.
  const posts = [...new Map((query.data?.pages ?? []).flatMap((page) => page.items).map((post) => [post.id, post])).values()];

  return (
    <>
      <h1>내 글</h1>
      <nav aria-label="글 목록 고르기">
        {FILTERS.map(([value, label]) => (
          <Link key={value} to={value === 'all' ? '/posts' : `/posts?filter=${value}`}
            aria-current={filter === value ? 'page' : undefined}>
            {label}
          </Link>
        ))}
      </nav>
      {filter === 'trash' && <p>휴지통의 글은 30일 뒤에 영구 삭제돼요.</p>}
      {query.isPending && <p role="status">불러오는 중이에요.</p>}
      {query.data && posts.length === 0 && <p>글이 없어요.</p>}
      <ul className="posts">
        {posts.map((post) => (
          <Post key={post.id} post={post} />
        ))}
      </ul>
      {query.error && (
        <ErrorNotice error={query.error as ApiError}
          onRetry={() => void (query.data ? query.fetchNextPage() : query.refetch())} />
      )}
      {query.hasNextPage && (
        <button type="button" disabled={query.isFetching} onClick={() => void query.fetchNextPage()}>
          더 보기
        </button>
      )}
    </>
  );
}

function Post({ post }: { post: PostItem }) {
  const client = useQueryClient();
  const [confirming, setConfirming] = useState(false);
  const [renewing, setRenewing] = useState(false);
  const [link, setLink] = useState<{ url: string; copied: boolean } | null>(null);
  const path = `/api/posts/${post.id}`;

  const showLink = async (url: string) => {
    let copied = false;
    try {
      await navigator.clipboard.writeText(url);
      copied = true;
    } catch {
      // 복사하지 못하면 주소를 보여주므로 직접 복사할 수 있다.
    }
    setLink({ url, copied });
  };

  const act = useMutation({
    mutationFn: (action: () => Promise<unknown>) => action(),
    // 실패해도 다시 읽는다. 다른 창에서 이미 바꾼 글일 수 있다.
    onSettled: () => client.invalidateQueries({ queryKey: POSTS }),
  });
  const copy = useMutation({
    mutationFn: () => request<PostDetail>(path),
    onSuccess: (detail) => (detail.share.url ? showLink(detail.share.url) : undefined),
  });
  const pending = act.isPending || copy.isPending;
  const run = (action: () => Promise<unknown>) => {
    setLink(null);
    act.mutate(action);
  };

  const published = post.state === 'PUBLISHED';
  const trashed = post.trashedAt !== null;
  const title = named(post);

  return (
    <li>
      <h2>{title}</h2>
      <p>
        {published ? `발행 ${day(post.publishedAt!)}` : '발행 전'}
        {published && post.hasDraft && ' · 고치는 중'}
        {' · 고친 날 '}
        {day(post.updatedAt)}
        {post.purgeAt && ` · ${day(post.purgeAt)}에 영구 삭제`}
      </p>
      {post.suspended && <SuspensionNotice id={post.id} />}
      {!trashed && (
        <p className="actions">
          {published && (
            <label>
              공개 범위{' '}
              <select aria-label={`${title} 공개 범위`} value={post.visibility} disabled={pending}
                onChange={(event) => {
                  const visibility = event.target.value;
                  run(() => request<ShareState>(`${path}/visibility`, { method: 'PUT', body: { visibility } }));
                }}>
                {VISIBILITIES.map(([value, label]) => (
                  <option key={value} value={value}
                    disabled={post.suspended && value !== 'PRIVATE' && value !== post.visibility}>
                    {label}
                  </option>
                ))}
              </select>
            </label>
          )}
          {published && post.visibility !== 'PRIVATE' && (
            <button type="button" disabled={pending} onClick={() => copy.mutate()}>
              링크 복사
            </button>
          )}
          {published && post.visibility === 'UNLISTED' && !post.suspended && (
            <button type="button" disabled={pending}
              onClick={() => {
                setLink(null);
                setRenewing(true);
              }}>
              새 링크 만들기
            </button>
          )}
          <button type="button" disabled={pending}
            onClick={() => run(() => request(`${path}/trash`, { method: 'PUT' }))}>
            휴지통으로
          </button>
        </p>
      )}
      {!trashed && renewing && (
        <div role="alertdialog" aria-label="새 링크 확인">
          <p>‘{title}’ 글의 새 링크를 만들까요? 예전 링크로는 더 볼 수 없게 돼요. 되돌릴 수 없어요.</p>
          <p className="actions">
            <button type="button" disabled={pending}
              onClick={() => {
                setRenewing(false);
                run(async () => {
                  const share = await request<ShareState>(`${path}/share-link`, { method: 'POST' });
                  await showLink(share.url!);
                });
              }}>
              새 링크 만들기
            </button>
            <button type="button" autoFocus onClick={() => setRenewing(false)}>
              취소
            </button>
          </p>
        </div>
      )}
      {trashed && !confirming && (
        <p className="actions">
          <button type="button" disabled={pending}
            onClick={() => run(() => request(`${path}/trash`, { method: 'DELETE' }))}>
            복원
          </button>
          <button type="button" disabled={pending} onClick={() => setConfirming(true)}>
            영구 삭제
          </button>
        </p>
      )}
      {trashed && confirming && (
        <div role="alertdialog" aria-label="영구 삭제 확인">
          <p>‘{title}’ 글을 영구 삭제할까요? 되돌릴 수 없어요.</p>
          <p className="actions">
            <button type="button" disabled={pending}
              onClick={() => run(() => request(path, { method: 'DELETE' }))}>
              영구 삭제
            </button>
            <button type="button" autoFocus disabled={pending} onClick={() => setConfirming(false)}>
              취소
            </button>
          </p>
        </div>
      )}
      {link && (
        <p role="status">
          {link.copied ? '링크를 복사했어요.' : '아래 주소를 복사해 주세요.'}
          <input aria-label={`${title} 주소`} readOnly value={link.url} onFocus={(event) => event.target.select()} />
        </p>
      )}
      {act.error && <ErrorNotice error={act.error as ApiError} />}
      {copy.error && <ErrorNotice error={copy.error as ApiError} onRetry={() => copy.mutate()} />}
    </li>
  );
}

/** 목록에는 사유가 없어 중단된 글만 상세를 읽는다. */
function SuspensionNotice({ id }: { id: number }) {
  const detail = useQuery({ queryKey: [...POSTS, 'detail', id], queryFn: () => request<PostDetail>(`/api/posts/${id}`) });
  return (
    <p role="alert">
      게시가 중단됐어요.{detail.data?.suspension && ` 사유: ${detail.data.suspension.notice}`}
    </p>
  );
}
