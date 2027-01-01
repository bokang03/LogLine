import { useQuery } from '@tanstack/react-query';
import { request } from '../../api/request';
import type { Account } from '../../api/types';
import { Loading } from '../../shared/Loading';

const PROVIDERS: Record<string, string> = { KAKAO: '카카오', GOOGLE: '구글', LOCAL: '개발용 로그인' };
const CONSENTS: Record<string, string> = { TERMS: '이용약관', PRIVACY: '개인정보처리방침', AGE_14: '만 14세 이상' };

const day = (value: string) => new Date(value).toLocaleDateString('ko-KR');
const megabytes = (bytes: number) => `${Math.round(bytes / (1024 * 1024)).toLocaleString('ko-KR')}MB`;

export function AccountScreen() {
  const query = useQuery({ queryKey: ['account'], queryFn: () => request<Account>('/api/account') });
  return (
    <>
      <h1>계정</h1>
      <Loading query={query}>
        {(account) => (
          <>
            <dl>
              <dt>닉네임</dt>
              <dd>{account.nickname}</dd>
              <dt>블로그 주소</dt>
              <dd>@{account.handle}</dd>
              <dt>로그인</dt>
              <dd>{PROVIDERS[account.provider] ?? account.provider}</dd>
              <dt>가입한 날</dt>
              <dd>{day(account.joinedAt)}</dd>
              <dt>이미지 용량</dt>
              <dd>
                {megabytes(account.usedBytes)} / {megabytes(account.quotaBytes)}
              </dd>
            </dl>
            <h2>동의한 항목</h2>
            <ul>
              {account.consents.map((consent) => (
                <li key={consent.type}>
                  {CONSENTS[consent.type] ?? consent.type} · 버전 {consent.version} · {day(consent.agreedAt)}
                </li>
              ))}
            </ul>
          </>
        )}
      </Loading>
    </>
  );
}
