import { QueryClientProvider } from '@tanstack/react-query';
import { createRoot } from 'react-dom/client';
import { createBrowserRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { createQueryClient } from './api/queryClient';
import './app.css';
import { routes } from './router';
import { meta } from './shared/meta';
import { installPreloadErrorHandler } from './shared/preloadError';
import { observeVersion } from './shared/version';

installPreloadErrorHandler();
// 이 화면을 만든 버전. API 응답의 값이 달라지면 새 배포가 있는 것이다(설계 4.6).
observeVersion(meta('logline-version'));
const router = createBrowserRouter(routes);
const queryClient = createQueryClient(() => void router.navigate('/login'));

createRoot(document.getElementById('root')!).render(
  <QueryClientProvider client={queryClient}>
    <RouterProvider router={router} />
  </QueryClientProvider>,
);
