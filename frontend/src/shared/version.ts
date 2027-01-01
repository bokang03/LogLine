// 처음 받은 X-App-Version을 기억하고, 달라지면 새 배포가 있다고 알린다(설계 4.6).
let first: string | null = null;
let changed = false;
const listeners = new Set<() => void>();

export function observeVersion(version: string | null): void {
  if (!version) {
    return;
  }
  if (first === null) {
    first = version;
  } else if (version !== first && !changed) {
    changed = true;
    listeners.forEach((listener) => listener());
  }
}

export function newVersionAvailable(): boolean {
  return changed;
}

export function subscribeVersion(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

/** 시험에서만 쓴다. */
export function resetVersion(): void {
  first = null;
  changed = false;
}
