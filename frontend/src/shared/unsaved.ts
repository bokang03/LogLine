// 저장하지 않은 글이 있는지. 편집기가 생기면 편집기가 정한다.
let unsaved = false;

export function setUnsaved(value: boolean): void {
  unsaved = value;
}

export function hasUnsaved(): boolean {
  return unsaved;
}
