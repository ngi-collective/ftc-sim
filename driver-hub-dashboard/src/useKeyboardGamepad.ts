import { useEffect, useRef, useState } from 'react';
import { NEUTRAL_GAMEPAD, type GamepadState } from './protocol';

/**
 * Keyboard stand-in for gamepad1, when the user has asked for one.
 *
 * <p>Held keys, not key events: an OpMode polls stick positions every loop, so what matters is
 * which keys are down right now. That state goes out the moment it changes &mdash; a key going
 * down or coming up &mdash; and again on a fixed interval as a heartbeat while any key is held.
 * Waiting for the interval alone added up to 50 ms between pressing W and the robot hearing about
 * it, on top of the control cycle; an autorepeating key that changes nothing sends nothing.</p>
 *
 * <p>With nothing held the heartbeat is silent: letting go already sent its one neutral frame.
 * A heartbeat of neutral input from an idle tab overwrote {@code gamepad1} every 50 ms for whoever
 * else was driving &mdash; another tab, a real pad, a script &mdash; so their stick presses were
 * dropped for seconds at a time.</p>
 *
 * <p>Switched off, this hook is silent in both directions: no key is captured, and nothing is sent
 * on the gamepad namespace. That matters beyond the local page &mdash; every connected dashboard
 * writes to the same {@code gamepad1}, so a tab left open streaming neutral input would fight
 * whoever is actually driving.</p>
 */
const KEY_MAP: Record<string, (state: GamepadState, held: boolean) => void> = {
  KeyW: (s, held) => (s.left_stick_y = held ? -1 : 0),
  KeyS: (s, held) => (s.left_stick_y = held ? 1 : 0),
  KeyA: (s, held) => (s.left_stick_x = held ? -1 : 0),
  KeyD: (s, held) => (s.left_stick_x = held ? 1 : 0),
  ArrowLeft: (s, held) => (s.right_stick_x = held ? -1 : 0),
  ArrowRight: (s, held) => (s.right_stick_x = held ? 1 : 0),
  ArrowUp: (s, held) => (s.right_stick_y = held ? -1 : 0),
  ArrowDown: (s, held) => (s.right_stick_y = held ? 1 : 0),
  ShiftLeft: (s, held) => (s.left_trigger = held ? 1 : 0),
  KeyI: (s, held) => (s.dpad_up = held),
  KeyK: (s, held) => (s.dpad_down = held),
  KeyJ: (s, held) => (s.dpad_left = held),
  KeyL: (s, held) => (s.dpad_right = held),
  KeyO: (s, held) => (s.options = held),
};

export const KEYBOARD_HELP = 'WASD drive · arrows turn · shift slow · IJKL d-pad · O options';

export const KEYBOARD_OFF = 'keyboard joysticks off — turn them on in the header';

const SAMPLE_INTERVAL_MS = 50;

/**
 * Whether a key belongs to whatever the user is typing in.
 *
 * <p>The listener is on the window, so without this the drive keys would eat characters out of the
 * dashboard's own text fields &mdash; naming a layout "wasd" would drive the robot instead.</p>
 */
function isTyping(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false;
  return (
    target.isContentEditable ||
    target instanceof HTMLInputElement ||
    target instanceof HTMLTextAreaElement ||
    target instanceof HTMLSelectElement
  );
}

/** The gamepad a set of held keys amounts to. Exported for its test. */
export function keyboardState(held: Iterable<string>): GamepadState {
  const state: GamepadState = { ...NEUTRAL_GAMEPAD };
  for (const code of held) KEY_MAP[code]?.(state, true);
  return state;
}

export function useKeyboardGamepad(
  send: (state: GamepadState) => void,
  enabled: boolean,
): GamepadState {
  const held = useRef(new Set<string>());
  const wasEnabled = useRef(false);
  const [snapshot, setSnapshot] = useState<GamepadState>({ ...NEUTRAL_GAMEPAD });

  useEffect(() => {
    if (!enabled) {
      held.current.clear();
      setSnapshot({ ...NEUTRAL_GAMEPAD });
      // Switching off mid-drive must let go of the sticks, but a dashboard that never had them
      // stays quiet: one neutral frame only, and only on the way out.
      if (wasEnabled.current) send({ ...NEUTRAL_GAMEPAD });
      wasEnabled.current = false;
      return;
    }

    wasEnabled.current = true;
    const push = () => {
      const state = keyboardState(held.current);
      setSnapshot(state);
      send(state);
    };

    const down = (event: KeyboardEvent) => {
      if (!KEY_MAP[event.code] || isTyping(event.target)) return;
      event.preventDefault();
      // Autorepeat fires keydown for a key already held; that is not a change worth a message.
      if (held.current.has(event.code)) return;
      held.current.add(event.code);
      push();
    };
    const up = (event: KeyboardEvent) => {
      if (held.current.delete(event.code)) push();
    };
    // Losing focus with a key down would otherwise leave the robot driving forever.
    const blur = () => {
      if (held.current.size === 0) return;
      held.current.clear();
      push();
    };

    window.addEventListener('keydown', down);
    window.addEventListener('keyup', up);
    window.addEventListener('blur', blur);
    // The heartbeat re-sends held keys, e.g. to a simulation that restarted mid-press. A neutral
    // heartbeat would only fight other drivers; see the class comment.
    const timer = setInterval(() => {
      if (held.current.size > 0) push();
    }, SAMPLE_INTERVAL_MS);
    return () => {
      window.removeEventListener('keydown', down);
      window.removeEventListener('keyup', up);
      window.removeEventListener('blur', blur);
      clearInterval(timer);
    };
  }, [enabled, send]);

  return snapshot;
}
