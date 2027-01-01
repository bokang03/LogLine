// 서버가 index.html의 <meta>에 넣은 값.
export function meta(name: string): string | null {
  return document.querySelector(`meta[name="${name}"]`)?.getAttribute('content') ?? null;
}
