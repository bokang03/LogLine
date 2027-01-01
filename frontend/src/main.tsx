import { QueryClientProvider } from '@tanstack/react-query';
import { createRoot } from 'react-dom/client';
import { createBrowserRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { createQueryClient } from './api/queryClient';
import './app.css';
import { routes } from './router';
import { installPreloadErrorHandler } from './shared/preloadError';

installPreloadErrorHandler();
const router = createBrowserRouter(routes);
const queryClient = createQueryClient(() => void router.navigate('/login'));

createRoot(document.getElementById('root')!).render(
  <QueryClientProvider client={queryClient}>
    <RouterProvider router={router} />
  </QueryClientProvider>,
);
