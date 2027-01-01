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

export type Blog = {
  handle: string;
  name: string;
  intro: string;
  theme: string;
  url: string;
  suspension: { scope: string; notice: string; since: string } | null;
};
