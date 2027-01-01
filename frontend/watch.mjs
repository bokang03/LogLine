// bootRun이 켜는 화면 파일 감시 프로세스. 파일을 저장하면 build/app/을 다시 만든다.
import { build } from 'vite';

// 백엔드가 끝나면(강제 종료 포함) 표준 입력이 닫힌다. 그때 함께 끝난다.
process.stdin.on('end', () => process.exit(0));
process.stdin.on('error', () => process.exit(0));
process.stdin.resume();

await build({ build: { watch: {} } });
