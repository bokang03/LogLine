import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import type { FormEvent } from 'react';
import { request, type ApiError } from '../../api/request';
import { SESSION } from '../../api/session';
import type { Blog } from '../../api/types';
import { FieldMessage, FormError, SubmitButton, fieldErrors, useFocusFirstError } from '../../shared/form';
import { Loading } from '../../shared/Loading';

const BLOG = ['blog'];

export function BlogSettingsScreen() {
  const query = useQuery({ queryKey: BLOG, queryFn: () => request<Blog>('/api/blog') });
  return (
    <>
      <h1>블로그 설정</h1>
      <Loading query={query}>{(blog) => <SettingsForm blog={blog} />}</Loading>
    </>
  );
}

type Values = { name: string; intro: string; theme: string };

function SettingsForm({ blog }: { blog: Blog }) {
  const client = useQueryClient();
  const save = useMutation({
    mutationFn: (values: Values) => request<Blog>('/api/blog', { method: 'PUT', body: values }),
    onSuccess: (saved) => {
      client.setQueryData(BLOG, saved);
      void client.invalidateQueries({ queryKey: SESSION });
    },
  });
  const error = save.error as ApiError | null;
  const errors = fieldErrors(error);
  const form = useFocusFirstError(errors, error);

  function submit(event: FormEvent) {
    event.preventDefault();
    const data = new FormData(form.current!);
    save.mutate({ name: String(data.get('name')), intro: String(data.get('intro')), theme: String(data.get('theme')) });
  }

  const described = (name: string) => ({
    'aria-invalid': name in errors,
    'aria-describedby': name in errors ? `${name}-error` : undefined,
  });

  return (
    <>
      <p>
        내 블로그:{' '}
        <a href={blog.url} target="_blank" rel="noreferrer">
          @{blog.handle}
        </a>
      </p>
      {blog.suspension && <p role="alert">게시가 중단됐어요. 사유: {blog.suspension.notice}</p>}
      <form ref={form} onSubmit={submit} noValidate>
        <p>
          <label>
            이름 (50자까지)
            <input name="name" defaultValue={blog.name} {...described('name')} />
          </label>
          <FieldMessage errors={errors} name="name" />
        </p>
        <p>
          <label>
            소개 (300자까지)
            <textarea name="intro" rows={4} defaultValue={blog.intro} {...described('intro')} />
          </label>
          <FieldMessage errors={errors} name="intro" />
        </p>
        <p>
          <label>
            테마{' '}
            <select name="theme" defaultValue={blog.theme} {...described('theme')}>
              <option value="BASIC">기본</option>
              <option value="PAPER">종이</option>
              <option value="NIGHT">밤</option>
            </select>
          </label>
          <FieldMessage errors={errors} name="theme" />
        </p>
        <SubmitButton label="저장" pending={save.isPending} error={error} />
      </form>
      {save.isSuccess && <p role="status">저장했어요.</p>}
      <FormError error={error} errors={errors} onRetry={() => save.mutate(save.variables!)} />
    </>
  );
}
