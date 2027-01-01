import { useMutation, useQueryClient } from '@tanstack/react-query';
import type { FormEvent } from 'react';
import { Navigate } from 'react-router';
import { request, type ApiError } from '../../api/request';
import { SESSION, useLogout, useSession } from '../../api/session';
import type { Session } from '../../api/types';
import { FieldMessage, FormError, SubmitButton, fieldErrors, useFocusFirstError } from '../../shared/form';
import { Loading } from '../../shared/Loading';
import { meta } from '../../shared/meta';

export function SignupScreen() {
  return (
    <Loading query={useSession()}>
      {(session) =>
        session.state === 'SIGNUP' ? (
          <SignupForm />
        ) : (
          <Navigate to={session.state === 'MEMBER' ? '/posts' : '/login'} replace />
        )
      }
    </Loading>
  );
}

type Values = {
  nickname: string;
  handle: string;
  blogName: string | null;
  terms: boolean;
  privacy: boolean;
  age14: boolean;
};

function SignupForm() {
  const client = useQueryClient();
  const logout = useLogout();
  const signup = useMutation({
    mutationFn: (values: Values) => request<Session>('/api/signup', { method: 'POST', body: values }),
    // 회원 상태가 되면 위의 화면이 내 글로 옮긴다.
    onSuccess: (session) => client.setQueryData(SESSION, session),
  });
  const error = signup.error as ApiError | null;
  const errors = fieldErrors(error, {
    HANDLE_TAKEN: 'handle',
    HANDLE_RESERVED: 'handle',
    CONSENT_REQUIRED: 'terms',
  });
  const form = useFocusFirstError(errors, error);

  function submit(event: FormEvent) {
    event.preventDefault();
    const data = new FormData(form.current!);
    const text = (name: string) => String(data.get(name) ?? '');
    signup.mutate({
      nickname: text('nickname'),
      handle: text('handle'),
      blogName: text('blogName').trim() || null,
      terms: data.has('terms'),
      privacy: data.has('privacy'),
      age14: data.has('age14'),
    });
  }

  const described = (name: string) => ({
    'aria-invalid': name in errors,
    'aria-describedby': name in errors ? `${name}-error` : undefined,
  });
  const blog = meta('logline-blog') ?? '';

  return (
    <>
      <h1>가입</h1>
      <form ref={form} onSubmit={submit} noValidate>
        <p>
          <label>
            닉네임 (20자까지)
            <input name="nickname" autoComplete="nickname" {...described('nickname')} />
          </label>
          <FieldMessage errors={errors} name="nickname" />
        </p>
        <p>
          <label>
            블로그 주소 (영문 소문자, 숫자, _ 3~20자. 나중에 바꿀 수 없어요)
            <input name="handle" autoCapitalize="none" spellCheck={false} {...described('handle')} />
          </label>
          <FieldMessage errors={errors} name="handle" />
        </p>
        <p>
          <label>
            블로그 이름 (비우면 "닉네임의 블로그")
            <input name="blogName" {...described('blogName')} />
          </label>
          <FieldMessage errors={errors} name="blogName" />
        </p>
        <p>
          <label>
            <input type="checkbox" name="terms" {...described('terms')} /> 이용약관에 동의해요
          </label>{' '}
          <a href={`${blog}/terms`} target="_blank" rel="noreferrer">
            약관 보기
          </a>
        </p>
        <p>
          <label>
            <input type="checkbox" name="privacy" /> 개인정보처리방침에 동의해요
          </label>{' '}
          <a href={`${blog}/privacy`} target="_blank" rel="noreferrer">
            방침 보기
          </a>
        </p>
        <p>
          <label>
            <input type="checkbox" name="age14" /> 만 14세 이상이에요
          </label>
          <FieldMessage errors={errors} name="terms" />
        </p>
        <SubmitButton label="가입하기" pending={signup.isPending} error={error} />
      </form>
      <FormError error={error} errors={errors} onRetry={() => signup.mutate(signup.variables!)} />
      <p>
        <button type="button" onClick={() => logout.mutate()} disabled={logout.isPending}>
          {error?.code === 'ALREADY_MEMBER' ? '다시 로그인' : '가입 그만두기'}
        </button>
      </p>
    </>
  );
}
