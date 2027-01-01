/// <reference types="vitest/config" />
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

export default defineConfig({
  plugins: [react()],
  build: {
    // 배포 파일의 app/에 들어간다. 파일 주소는 /assets/app/이고 이름에 해시가 붙는다.
    outDir: 'build/app',
    assetsDir: 'assets/app',
    // 작업 주소의 CSP가 data: 주소를 허용하지 않는다(설계 4.6).
    assetsInlineLimit: 0,
    sourcemap: false,
    license: { fileName: 'assets/app/licenses.md' },
  },
  test: { environment: 'jsdom' },
});
