// 설계 3.3, 3.4의 응답. 예시는 contract/에 있고 서버 시험과 같이 쓴다.
export type Session = {
  state: 'ANONYMOUS' | 'SIGNUP' | 'MEMBER';
  csrfToken: string;
  signupProvider: string | null;
  member: { nickname: string; handle: string; blogUrl: string; admin: boolean } | null;
};

export type Account = {
  provider: string;
  nickname: string;
  handle: string;
  joinedAt: string;
  consents: { type: string; version: string; agreedAt: string }[];
  usedBytes: number;
  quotaBytes: number;
};

export type Visibility = 'PUBLIC' | 'UNLISTED' | 'PRIVATE';

// 설계 3.5의 글. 화면이 쓰는 값만 적는다.
export type PostItem = {
  id: number;
  title: string;
  state: 'DRAFT' | 'PUBLISHED';
  visibility: Visibility;
  hasDraft: boolean;
  suspended: boolean;
  trashedAt: string | null;
  purgeAt: string | null;
  publishedAt: string | null;
  updatedAt: string;
};

export type PostPage = { items: PostItem[]; nextCursor: string | null };

export type ShareState = { visibility: Visibility; url: string | null };

export type PostDetail = {
  share: ShareState;
  suspension: { notice: string; since: string } | null;
};

export type Blog = {
  handle: string;
  name: string;
  intro: string;
  theme: string;
  url: string;
  suspension: { scope: string; notice: string; since: string } | null;
};
