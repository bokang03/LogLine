import { render, screen } from '@testing-library/react';
import { expect, test } from 'vitest';
import { App } from './App';

test('빈 화면에 서비스 이름과 준비 중 안내가 보인다', () => {
  render(<App />);

  expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('LogLine');
  expect(screen.getByText('준비 중이에요.')).toBeDefined();
});
