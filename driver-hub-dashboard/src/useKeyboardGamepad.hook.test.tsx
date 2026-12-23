// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { GamepadState } from './protocol';
import { NEUTRAL_GAMEPAD } from './protocol';
import { useKeyboardGamepad } from './useKeyboardGamepad';

/**
 * What the keyboard stand-in puts on the wire, rendered for real with fake timers.
 *
 * <p>The regression this pins: an enabled but idle tab streamed neutral input every 50 ms, and
 * every connected dashboard writes the same {@code gamepad1}, so a forgotten tab silently erased
 * whoever else was driving.</p>
 */
declare global {
  var IS_REACT_ACT_ENVIRONMENT: boolean;
}

globalThis.IS_REACT_ACT_ENVIRONMENT = true;

const host = document.createElement('div');
document.body.append(host);
const root = createRoot(host);

function Keyboard({ send, enabled }: { send: (state: GamepadState) => void; enabled: boolean }) {
  useKeyboardGamepad(send, enabled);
  return null;
}

function key(type: 'keydown' | 'keyup', code: string): void {
  act(() => {
    window.dispatchEvent(new KeyboardEvent(type, { code, bubbles: true }));
  });
}

beforeEach(() => {
  vi.useFakeTimers();
});

afterEach(() => {
  act(() => root.render(null));
  vi.useRealTimers();
});

describe('useKeyboardGamepad on the wire', () => {
  it('sends nothing while enabled with no key held', () => {
    const send = vi.fn();
    act(() => root.render(<Keyboard send={send} enabled />));
    act(() => {
      vi.advanceTimersByTime(1_000);
    });
    expect(send).not.toHaveBeenCalled();
  });

  it('sends a press at once, repeats it while held, and goes quiet after one release', () => {
    const send = vi.fn();
    act(() => root.render(<Keyboard send={send} enabled />));

    key('keydown', 'KeyW');
    expect(send).toHaveBeenCalledTimes(1);
    expect(send.mock.lastCall?.[0].left_stick_y).toBe(-1);

    act(() => {
      vi.advanceTimersByTime(200);
    });
    expect(send.mock.calls.length).toBeGreaterThan(1);
    expect(send.mock.calls.every(([state]) => state.left_stick_y === -1)).toBe(true);

    key('keyup', 'KeyW');
    const afterRelease = send.mock.calls.length;
    expect(send.mock.lastCall?.[0]).toEqual(NEUTRAL_GAMEPAD);

    act(() => {
      vi.advanceTimersByTime(1_000);
    });
    expect(send.mock.calls.length).toBe(afterRelease);
  });
});
