import { describe, expect, it } from 'vitest';
import { NEUTRAL_GAMEPAD } from './protocol';
import { keyboardState } from './useKeyboardGamepad';

describe('keyboardState', () => {
  it('is neutral with nothing held', () => {
    expect(keyboardState([])).toEqual(NEUTRAL_GAMEPAD);
  });

  it('maps held keys onto sticks and buttons', () => {
    const state = keyboardState(['KeyW', 'ArrowRight', 'KeyI']);
    expect(state.left_stick_y).toBe(-1);
    expect(state.right_stick_x).toBe(1);
    expect(state.dpad_up).toBe(true);
    expect(state.left_stick_x).toBe(0);
  });

  it('ignores keys that drive nothing', () => {
    expect(keyboardState(['KeyQ', 'Space'])).toEqual(NEUTRAL_GAMEPAD);
  });
});
