// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, describe, expect, it, vi } from 'vitest';
import example from './example-robot.fixture.json';
import { ConfigBuilder, type ConfigBuilderProps } from './ConfigBuilder';

/**
 * The builder, rendered, driven the way a person drives it: by the controls. The socket is
 * replaced by the props the dashboard hook would pass, so what is asserted is what the page sends
 * on save and what it shows after a reload.
 */
declare global {
  var IS_REACT_ACT_ENVIRONMENT: boolean;
}

globalThis.IS_REACT_ACT_ENVIRONMENT = true;

const host = document.createElement('div');
document.body.append(host);
const root = createRoot(host);

afterEach(() => {
  act(() => root.render(null));
});

function props(overrides: Partial<ConfigBuilderProps> = {}): ConfigBuilderProps {
  return {
    connected: true,
    configs: { configs: ['example'], directory: '/team/robot-config' },
    loaded: null,
    saved: null,
    error: null,
    configName: null,
    onOpen: vi.fn(),
    onLoad: vi.fn(),
    onSave: vi.fn(),
    onDirtyChange: vi.fn(),
    ...overrides,
  };
}

function show(p: ConfigBuilderProps): void {
  act(() => root.render(<ConfigBuilder {...p} />));
}

function section(title: string): HTMLElement {
  return host.querySelector(`section[aria-label="${title}"]`) as HTMLElement;
}

function buttonIn(scope: ParentNode, text: string): HTMLButtonElement {
  const found = [...scope.querySelectorAll('button')].find((b) => b.textContent === text);
  if (!found) throw new Error(`no button "${text}"`);
  return found;
}

/** Types into a React-controlled input, which ignores a bare .value assignment. */
function type(input: HTMLInputElement, value: string): void {
  const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
  act(() => {
    setter.call(input, value);
    input.dispatchEvent(new Event('input', { bubbles: true }));
  });
}

function click(element: HTMLElement): void {
  act(() => element.click());
}

describe('the config builder', () => {
  it('asks for the file the address names, and shows its devices once it arrives', () => {
    const p = props({ configName: 'example' });
    show(p);
    expect(p.onLoad).toHaveBeenCalledWith('example');

    show({ ...p, loaded: { name: 'example', config: example } });
    const motors = [...section('motors').querySelectorAll<HTMLInputElement>('input[aria-label="motor name"]')];
    expect(motors.map((input) => input.value)).toEqual(['FL', 'FR', 'BL', 'BR', 'flywheel']);
    expect(host.textContent).not.toContain('unsaved');
  });

  it('adds, edits and removes devices, and saves exactly the edited document', () => {
    const p = props({ configName: 'example', loaded: { name: 'example', config: example } });
    show(p);

    click(buttonIn(section('servos'), '+ add servo'));
    const servoNames = section('servos').querySelectorAll<HTMLInputElement>('input[aria-label="servo name"]');
    type(servoNames[1], 'claw');

    const rpm = section('motors').querySelector<HTMLInputElement>('input[aria-label="rpm"]')!;
    type(rpm, '435');

    click(section('sensors').querySelector<HTMLButtonElement>('button[aria-label="remove battery"]')!);

    expect(host.textContent).toContain('unsaved');
    expect(p.onDirtyChange).toHaveBeenLastCalledWith(true);

    click(buttonIn(host, 'save'));
    expect(p.onSave).toHaveBeenCalledTimes(1);
    const [name, saved] = (p.onSave as ReturnType<typeof vi.fn>).mock.calls[0];
    expect(name).toBe('example');
    expect(saved.servos).toEqual({ intake: example.servos.intake, claw: { type: 'positional' } });
    expect(saved.motors.FL.rpm).toBe(435);
    expect(Object.keys(saved.sensors)).toEqual(['intakeTouch', 'intakeColor', 'frontRange']);
    // Everything the page does not draw went back as it came.
    expect(saved.chassis).toEqual(example.chassis);
    expect(saved.launchers).toEqual(example.launchers);
    expect(saved.camera).toEqual(example.camera);

    // The server answers; the page is clean and says what to commit.
    show({ ...p, saved: { name: 'example', path: '/team/robot-config/example.json' } });
    expect(host.textContent).not.toContain('unsaved');
    expect(host.textContent).toContain('wrote /team/robot-config/example.json');
  });

  it('adds an intake with storage, chooses its devices, and saves what the loader reads', () => {
    const p = props({ configName: 'example', loaded: { name: 'example', config: example } });
    show(p);
    click(buttonIn(section('motors'), '+ add motor'));
    const names = section('motors').querySelectorAll<HTMLInputElement>('input[aria-label="motor name"]');
    type(names[names.length - 1], 'feeder');

    click(buttonIn(section('intake'), '+ add intake'));
    click(buttonIn(section('intake'), '+ add storage'));
    const field = (label: string) =>
      section('intake').querySelector<HTMLInputElement & HTMLSelectElement>(`[aria-label="${label}"]`)!;
    const options = [...field('storage feeder').querySelectorAll('option')];
    expect(options.map((option) => option.textContent)).toEqual(['intake', 'feeder']);

    // The servo and the motor trade jobs, to show the choice is what is saved.
    const choose = (label: string, name: string) =>
      act(() => {
        const option = [...field(label).querySelectorAll('option')].find((o) => o.textContent === name)!;
        field(label).value = option.value;
        field(label).dispatchEvent(new Event('change', { bubbles: true }));
      });
    choose('storage intake', 'feeder');
    choose('storage feeder', 'intake');
    type(field('holds'), '3');
    type(field('s per ball'), '0.4');
    type(field('fwd m'), '0.25');

    click(buttonIn(host, 'save'));
    const saved = (p.onSave as ReturnType<typeof vi.fn>).mock.calls[0][1];
    expect(saved.intake.mouth.forwardMetres).toBe(0.25);
    expect(saved.intake.storage).toEqual({
      intakeDevice: 'feeder',
      feederDevice: 'intake',
      launcher: 'flywheel',
      capacity: 3,
      secondsPerBall: 0.4,
    });

    click(buttonIn(section('intake'), 'remove storage'));
    click(buttonIn(host, 'save'));
    const without = (p.onSave as ReturnType<typeof vi.fn>).mock.calls[1][1];
    expect(Object.keys(without.intake)).toEqual(['mouth']);
  });

  it('reloads a saved config into the page as it was saved', () => {
    // Save from one page...
    const first = props({ configName: 'example', loaded: { name: 'example', config: example } });
    show(first);
    click(buttonIn(section('motors'), '+ add motor'));
    click(buttonIn(host, 'save'));
    const written = (first.onSave as ReturnType<typeof vi.fn>).mock.calls[0][1];
    act(() => root.render(null));

    // ...and open it fresh, as a reload would.
    show(props({ configName: 'example', loaded: { name: 'example', config: written } }));
    const motors = [...section('motors').querySelectorAll<HTMLInputElement>('input[aria-label="motor name"]')];
    expect(motors.map((input) => input.value)).toEqual(['FL', 'FR', 'BL', 'BR', 'flywheel', 'motor1']);
    expect(host.textContent).not.toContain('unsaved');
  });

  it('holds save back until the named file has loaded, so a slow load is never overwritten', () => {
    const p = props({ configName: 'example' });
    show(p);
    expect(buttonIn(host, 'save').disabled).toBe(true);
    show({ ...p, loaded: { name: 'example', config: example } });
    expect(buttonIn(host, 'save').disabled).toBe(false);
  });

  it('keeps unsaved edits when a reconnect loads the same file again', () => {
    const p = props({ configName: 'example', loaded: { name: 'example', config: example } });
    show(p);
    click(buttonIn(section('motors'), '+ add motor'));
    show({ ...p, loaded: { name: 'example', config: { ...example } } });
    const motors = section('motors').querySelectorAll('input[aria-label="motor name"]');
    expect(motors).toHaveLength(6);
    expect(host.textContent).toContain('unsaved');
  });

  it('lets a number be typed starting with a minus sign', () => {
    show(props({ configName: 'example', loaded: { name: 'example', config: example } }));
    const rpm = section('motors').querySelector<HTMLInputElement>('input[aria-label="rpm"]')!;
    type(rpm, '-');
    expect(rpm.value).toBe('-');
    type(rpm, '-3');
    expect(rpm.value).toBe('-3');
  });

  it('holds save back on half-typed number text rather than reading it as empty', () => {
    show(props({ configName: 'example', loaded: { name: 'example', config: example } }));
    const height = host.querySelector<HTMLInputElement>('input[aria-label="height m"][placeholder="deck"]')!;
    type(height, '-');
    expect(height.value).toBe('-');
    expect(buttonIn(host, 'save').disabled).toBe(true);
  });

  it('holds save back while a device name is blank or taken, and says why', () => {
    show(props({ configName: 'example', loaded: { name: 'example', config: example } }));
    const fr = section('motors').querySelectorAll<HTMLInputElement>('input[aria-label="motor name"]')[1];
    type(fr, 'FL');
    expect(buttonIn(host, 'save').disabled).toBe(true);
    expect(host.textContent).toContain('"FL" names 2 devices');
  });

  it('shows the loader\'s refusal and keeps the edits', () => {
    const p = props({ configName: 'example', loaded: { name: 'example', config: example } });
    show(p);
    click(buttonIn(section('servos'), '+ add servo'));
    click(buttonIn(host, 'save'));
    show({ ...p, error: 'IllegalArgumentException: not saved, "example" would not load: bad' });
    expect(host.textContent).toContain('would not load: bad');
    expect(host.textContent).toContain('unsaved');
  });

  it('starts a new robot with a drivetrain and asks for a file name before saving', () => {
    const p = props();
    show(p);
    expect(buttonIn(host, 'save').disabled).toBe(true);
    type(host.querySelector<HTMLInputElement>('input[aria-label="file name"]')!, 'practice bot');
    click(buttonIn(host, 'save'));
    expect((p.onSave as ReturnType<typeof vi.fn>).mock.calls[0][0]).toBe('practice bot');
    show({ ...p, saved: { name: 'practice bot', path: '/team/robot-config/practice bot.json' } });
    // The address follows the file that now exists, so a reload reopens it.
    expect(p.onOpen).toHaveBeenCalledWith('practice bot');
  });

  it('offers a new robot under the name a waiting server needs, and says why it is here', () => {
    const setup = { name: 'example', problem: 'no robot configuration at /t/robot-config/example.json' };
    const p = props({ configs: { configs: [], directory: '/t/robot-config' }, setup });
    show(p);
    const file = host.querySelector<HTMLInputElement>('input[aria-label="file name"]')!;
    expect(file.value).toBe('example');
    expect(host.querySelector('[role="status"]')?.textContent).toContain(setup.problem);
    expect(host.querySelector('[role="status"]')?.textContent).toContain('"example"');

    click(buttonIn(host, 'save'));
    expect(p.onSave).toHaveBeenCalledWith('example', expect.objectContaining({ version: 1 }));
  });

  it('does not overwrite a name someone typed, and says nothing once the server has a robot', () => {
    const setup = { name: 'example', problem: 'gone' };
    const p = props({ setup });
    show(p);
    const file = host.querySelector<HTMLInputElement>('input[aria-label="file name"]')!;
    type(file, 'comp');
    show({ ...p, setup: { ...setup } });
    expect(file.value).toBe('comp');

    show({ ...p, setup: null });
    expect(host.querySelector('[role="status"]')).toBeNull();
  });

  it('adds a pinpoint, configures it, saves it, and shows it again after a reload', () => {
    const p = props({ configName: 'example', loaded: { name: 'example', config: example } });
    show(p);
    const pinpoint = () => section('pinpoint');
    expect(pinpoint().textContent).toContain('none');
    click(buttonIn(pinpoint(), '+ add pinpoint'));

    type(pinpoint().querySelector<HTMLInputElement>('input[aria-label="pinpoint name"]')!, 'odo');
    type(pinpoint().querySelector<HTMLInputElement>('input[aria-label="x pod left m"]')!, '0.12');
    type(pinpoint().querySelector<HTMLInputElement>('input[aria-label="y pod fwd m"]')!, '-0.04');
    const pod = pinpoint().querySelector<HTMLSelectElement>('select[aria-label="pod type"]')!;
    act(() => {
      pod.value = 'Swingarm pod';
      pod.dispatchEvent(new Event('change', { bubbles: true }));
    });
    click(buttonIn(pinpoint(), 'x reversed'));

    click(buttonIn(host, 'save'));
    const written = (p.onSave as ReturnType<typeof vi.fn>).mock.calls[0][1];
    expect(written.pinpoint).toEqual({
      name: 'odo',
      xPodLeftMetres: 0.12,
      yPodForwardMetres: -0.04,
      ticksPerMm: 13.26291192,
      xPodReversed: true,
      yPodReversed: false,
    });
    // The rest of the document went back as it came.
    const { pinpoint: _added, ...rest } = written;
    expect(rest).toEqual(example);

    // Reloaded, the page shows what was saved and has nothing unsaved.
    act(() => root.render(null));
    const reloaded = props({ configName: 'example', loaded: { name: 'example', config: written } });
    show(reloaded);
    expect(pinpoint().querySelector<HTMLInputElement>('input[aria-label="pinpoint name"]')!.value).toBe('odo');
    expect(pinpoint().querySelector<HTMLInputElement>('input[aria-label="x pod left m"]')!.value).toBe('0.12');
    expect(pinpoint().querySelector<HTMLInputElement>('input[aria-label="ticks/mm"]')!.value).toBe('13.26291192');
    expect(pinpoint().querySelector<HTMLSelectElement>('select[aria-label="pod type"]')!.value).toBe('Swingarm pod');
    expect(host.textContent).not.toContain('unsaved');

    // Removed, the file says "none" by leaving the block out.
    click(buttonIn(pinpoint(), 'remove pinpoint'));
    expect(pinpoint().textContent).toContain('none');
    click(buttonIn(host, 'save'));
    const removed = (reloaded.onSave as ReturnType<typeof vi.fn>).mock.calls[0][1];
    expect(removed).toEqual(example);
  });

  it('holds save back when the pinpoint shares a name with another device', () => {
    show(props({ configName: 'example', loaded: { name: 'example', config: example } }));
    click(buttonIn(section('pinpoint'), '+ add pinpoint'));
    type(section('pinpoint').querySelector<HTMLInputElement>('input[aria-label="pinpoint name"]')!, 'imu');
    expect(buttonIn(host, 'save').disabled).toBe(true);
    expect(host.textContent).toContain('"imu" names 2 devices');
  });

  it('edits the webcam mount and saves it, keeping the rest of the camera block', () => {
    const p = props({ configName: 'example', loaded: { name: 'example', config: example } });
    show(p);
    const webcam = section('webcam');
    type(webcam.querySelector<HTMLInputElement>('input[aria-label="camera name"]')!, 'Webcam 2');
    type(webcam.querySelector<HTMLInputElement>('input[aria-label="pitch °"]')!, '20');
    type(webcam.querySelector<HTMLInputElement>('input[aria-label="fps"]')!, '15');
    // Empty height means the deck; the key goes, rather than a null the loader would refuse.
    type(webcam.querySelector<HTMLInputElement>('input[aria-label="height m"]')!, '');
    expect(buttonIn(host, 'save').disabled).toBe(false);
    click(buttonIn(host, 'save'));
    const written = (p.onSave as ReturnType<typeof vi.fn>).mock.calls[0][1];
    const { heightMetres: _deck, ...camera } = example.camera;
    expect(written.camera).toEqual({ ...camera, name: 'Webcam 2', pitchDegrees: 20, framesPerSecond: 15 });

    act(() => root.render(null));
    show(props({ configName: 'example', loaded: { name: 'example', config: written } }));
    expect(section('webcam').querySelector<HTMLInputElement>('input[aria-label="pitch °"]')!.value).toBe('20');
    expect(section('webcam').querySelector<HTMLInputElement>('input[aria-label="height m"]')!.value).toBe('');
  });

  it('edits the chassis size, holds save back on a non-positive one, and reloads it', () => {
    const p = props({ configName: 'example', loaded: { name: 'example', config: example } });
    show(p);
    const chassis = () => section('chassis');
    const input = (label: string) => chassis().querySelector<HTMLInputElement>(`input[aria-label="${label}"]`)!;
    expect(input('width m').value).toBe('0.38');
    type(input('length m'), '0');
    expect(buttonIn(host, 'save').disabled).toBe(true);
    expect(host.textContent).toContain('chassis: lengthMetres must be a positive number');
    type(input('width m'), '0.4572');
    type(input('length m'), '0.4572');
    type(input('mass kg'), '12.5');
    click(buttonIn(host, 'save'));
    const written = (p.onSave as ReturnType<typeof vi.fn>).mock.calls[0][1];
    expect(written.chassis).toEqual({
      ...example.chassis,
      widthMetres: 0.4572,
      lengthMetres: 0.4572,
      massKilograms: 12.5,
    });

    act(() => root.render(null));
    show(props({ configName: 'example', loaded: { name: 'example', config: written } }));
    expect(input('length m').value).toBe('0.4572');
  });

  it('edits a sensor\'s mount, adds a distance sensor, and reloads them as saved', () => {
    const p = props({ configName: 'example', loaded: { name: 'example', config: example } });
    show(p);
    const sensors = () => section('sensors');
    const touch = () => sensors().querySelector<HTMLElement>('[data-device="intakeTouch"]')!;
    type(touch().querySelector<HTMLInputElement>('input[aria-label="fwd m"]')!, '0.3');

    click(buttonIn(sensors(), '+ add sensor'));
    const added = sensors().querySelector<HTMLElement>('[data-device="sensor1"]')!;
    const kind = added.querySelector<HTMLSelectElement>('select[aria-label="sensor type"]')!;
    act(() => {
      kind.value = 'distance';
      kind.dispatchEvent(new Event('change', { bubbles: true }));
    });
    const sensor1 = () => sensors().querySelector<HTMLElement>('[data-device="sensor1"]')!;
    type(sensor1().querySelector<HTMLInputElement>('input[aria-label="yaw °"]')!, '90');
    type(sensor1().querySelector<HTMLInputElement>('input[aria-label="range m"]')!, '1.5');

    click(buttonIn(host, 'save'));
    const written = (p.onSave as ReturnType<typeof vi.fn>).mock.calls[0][1];
    expect(written.sensors.intakeTouch.volume).toEqual({ ...example.sensors.intakeTouch.volume, forwardMetres: 0.3 });
    expect(written.sensors.sensor1).toEqual({
      type: 'distance',
      forwardMetres: 0.2,
      leftMetres: 0.0,
      heightMetres: 0.05,
      yawDegrees: 90,
      pitchDegrees: 0.0,
      maxRangeMetres: 1.5,
    });

    act(() => root.render(null));
    show(props({ configName: 'example', loaded: { name: 'example', config: written } }));
    expect(touch().querySelector<HTMLInputElement>('input[aria-label="fwd m"]')!.value).toBe('0.3');
    expect(sensor1().querySelector<HTMLInputElement>('input[aria-label="yaw °"]')!.value).toBe('90');
    click(sensors().querySelector<HTMLButtonElement>('button[aria-label="remove sensor1"]')!);
    expect(sensors().querySelector('[data-device="sensor1"]')).toBeNull();
  });

  it('saves the example robot untouched exactly as it was read', () => {
    const p = props({ configName: 'example', loaded: { name: 'example', config: example } });
    show(p);
    click(buttonIn(host, 'save'));
    const written = (p.onSave as ReturnType<typeof vi.fn>).mock.calls[0][1];
    expect(JSON.stringify(written)).toBe(JSON.stringify(example));
  });
});
