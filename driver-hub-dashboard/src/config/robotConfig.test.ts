import { describe, expect, it } from 'vitest';
import example from './example-robot.fixture.json';
import {
  PINPOINT_PODS,
  addDevice,
  blockFields,
  devicesOf,
  disablePinpoint,
  enablePinpoint,
  fromDocument,
  newRobot,
  problems,
  removeDevice,
  renameDevice,
  setBlockField,
  setBlockName,
  setDeviceField,
  setDeviceType,
  setDeviceVolumeField,
  toDocument,
  type BuilderState,
} from './robotConfig';

/**
 * The builder's model against the real example robot. The test that matters most is the first:
 * opening a file and saving it untouched must write back the same document, every block the page
 * does not draw included.
 */
describe('the robot config model', () => {
  it('round-trips the example robot without losing or reordering anything', () => {
    const state = fromDocument(example);
    expect(toDocument(state)).toEqual(example);
    expect(Object.keys(toDocument(state))).toEqual(Object.keys(example));
    expect(devicesOf(state, 'motor').map((row) => row.name)).toEqual(['FL', 'FR', 'BL', 'BR', 'flywheel']);
    expect(devicesOf(state, 'servo').map((row) => row.name)).toEqual(['intake']);
    expect(devicesOf(state, 'sensor').map((row) => row.name)).toEqual([
      'intakeTouch',
      'intakeColor',
      'frontRange',
      'battery',
    ]);
  });

  it('adds devices with fresh names and fields the loader accepts, and removes them', () => {
    let state = fromDocument(example);
    state = addDevice(state, 'servo');
    state = addDevice(state, 'servo');
    const servos = devicesOf(state, 'servo');
    expect(servos.map((row) => row.name)).toEqual(['intake', 'servo1', 'servo2']);
    expect(servos[1].fields).toEqual({ type: 'positional' });
    expect(problems(state, 'example')).toEqual([]);

    state = removeDevice(state, 'servo', servos[1].id);
    expect(toDocument(state).servos).toEqual({ intake: example.servos.intake, servo2: { type: 'positional' } });
  });

  it('edits a motor field and keeps the rest of its block', () => {
    let state = fromDocument(example);
    const fl = devicesOf(state, 'motor')[0];
    state = setDeviceField(state, 'motor', fl.id, 'rpm', 435);
    expect((toDocument(state).motors as Record<string, unknown>).FL).toEqual({ ...example.motors.FL, rpm: 435 });
  });

  it('carries a launcher with its motor when the motor is renamed, and drops it when deleted', () => {
    let state = fromDocument(example);
    const flywheel = devicesOf(state, 'motor').find((row) => row.name === 'flywheel')!;
    state = renameDevice(state, 'motor', flywheel.id, 'shooter');
    expect(Object.keys(toDocument(state).launchers as object)).toEqual(['shooter']);

    state = removeDevice(state, 'motor', flywheel.id);
    expect(toDocument(state).launchers).toBeUndefined();
  });

  it('keeps each launcher with its own motor through a rename that briefly duplicates a name', () => {
    const two = {
      ...example,
      motors: { ...example.motors, left: example.motors.flywheel, right: example.motors.flywheel },
      launchers: { left: { tag: 'L' }, right: { tag: 'R' } },
    };
    let state = fromDocument(two);
    const left = devicesOf(state, 'motor').find((row) => row.name === 'left')!;
    state = renameDevice(state, 'motor', left.id, 'right');
    state = renameDevice(state, 'motor', left.id, 'right2');
    expect(toDocument(state).launchers).toEqual({ right: { tag: 'R' }, right2: { tag: 'L' } });
  });

  it('refuses a robot missing a drive wheel, which would only fail at INIT', () => {
    let state = fromDocument(example);
    const fl = devicesOf(state, 'motor').find((row) => row.name === 'FL')!;
    state = setDeviceField(state, 'motor', fl.id, 'role', 'mechanism');
    expect(problems(state, 'example')).toContain(
      'a mecanum drivetrain needs exactly one "frontLeft" motor, not 0',
    );
  });

  it('writes a device named __proto__ as a key', () => {
    let state = fromDocument(example);
    const first = devicesOf(state, 'motor')[0];
    state = renameDevice(state, 'motor', first.id, '__proto__');
    const motors = toDocument(state).motors as object;
    expect(Object.hasOwn(motors, '__proto__')).toBe(true);
    expect(JSON.parse(JSON.stringify(toDocument(state))).motors).toHaveProperty(['__proto__']);
  });

  describe('an intake with storage', () => {
    const storing = {
      ...example,
      intake: {
        mouth: example.launchers.flywheel.mouth,
        storage: { intakeDevice: 'intake', feederDevice: 'FL', launcher: 'flywheel', secondsPerBall: 0.25 },
      },
    };
    const storageOf = (state: BuilderState) =>
      (toDocument(state).intake as { storage: Record<string, unknown> }).storage;

    it('keeps naming its devices while one is retyped through another one\'s name', () => {
      let state = fromDocument(storing);
      expect(toDocument(state)).toEqual(storing);
      const feeder = devicesOf(state, 'motor').find((row) => row.name === 'FL')!;
      const intake = devicesOf(state, 'servo')[0];
      for (const typed of ['intake', 'intakeF', 'feeder']) state = renameDevice(state, 'motor', feeder.id, typed);
      state = renameDevice(state, 'servo', intake.id, 'roller');

      expect(storageOf(state)).toEqual({ ...storing.intake.storage, intakeDevice: 'roller', feederDevice: 'feeder' });
    });

    it('is reported, not dropped, when a device it needs is deleted or can no longer spin', () => {
      let state = fromDocument(storing);
      const intake = devicesOf(state, 'servo')[0];
      expect(problems(state, 'example')).toEqual([]);
      const complaint = ['intake storage: intakeDevice must be a motor or a continuous servo'];
      expect(problems(setDeviceType(state, 'servo', intake.id, 'positional'), 'example')).toEqual(complaint);
      state = removeDevice(state, 'servo', intake.id);
      expect(toDocument(state).intake).toEqual(storing.intake);
      expect(problems(state, 'example')).toEqual(complaint);
    });

    it('survives swapping its servo for a motor of the same name', () => {
      let state = fromDocument(storing);
      state = removeDevice(state, 'servo', devicesOf(state, 'servo')[0].id);
      state = addDevice(state, 'motor');
      const added = devicesOf(state, 'motor').at(-1)!;
      state = renameDevice(state, 'motor', added.id, 'intake');
      expect(toDocument(state).intake).toEqual(storing.intake);
      state = renameDevice(state, 'motor', added.id, 'INTAKE');
      expect(storageOf(state).intakeDevice).toBe('INTAKE');
    });
  });

  it('gives a sensor the geometry its new type needs when the type changes', () => {
    let state = fromDocument(example);
    const touch = devicesOf(state, 'sensor')[0];
    state = setDeviceType(state, 'sensor', touch.id, 'distance');
    const fields = devicesOf(state, 'sensor')[0].fields;
    expect(fields.type).toBe('distance');
    expect(fields.volume).toBeUndefined();
    expect(fields.maxRangeMetres).toBeGreaterThan(0);
  });

  it('omits optional device sections that are empty, as the hand-written files do', () => {
    const document = toDocument(newRobot());
    expect(Object.keys(document.motors as object)).toEqual(['FL', 'FR', 'BL', 'BR']);
    expect('servos' in document).toBe(false);
    expect('sensors' in document).toBe(false);
  });

  it('names what would stop a save before anything is sent', () => {
    let state = newRobot();
    expect(problems(state, 'my robot')).toEqual([]);
    expect(problems(state, '../x')).toHaveLength(1);
    expect(problems(state, 'field')).toHaveLength(1);

    const fl = devicesOf(state, 'motor')[0];
    state = renameDevice(state, 'motor', fl.id, 'FR');
    expect(problems(state, 'my robot')).toContain('"FR" names 2 devices');

    state = setDeviceField(state, 'motor', fl.id, 'rpm', null);
    expect(problems(state, 'my robot')).toContain('motor "FR": rpm must be a positive number');

    // Names are one namespace across kinds, as hardwareMap.get sees them.
    let clash = addDevice(newRobot(), 'servo');
    clash = renameDevice(clash, 'servo', devicesOf(clash, 'servo')[0].id, 'imu');
    expect(problems(clash, 'x')).toContain('"imu" names 2 devices');
  });

  it('opens a document that would not load, rather than refusing it', () => {
    const state = fromDocument({ version: 1, name: 'half', motors: 'oops' });
    expect(devicesOf(state, 'motor')).toEqual([]);
    expect(problems(state, 'half')).toContain('a robot needs at least one motor');
  });

  it('round-trips the example robot with a pinpoint and keys from a newer build', () => {
    const document = {
      ...example,
      pinpoint: {
        name: 'odo',
        xPodLeftMetres: 0.1,
        yPodForwardMetres: -0.05,
        ticksPerMm: 13.26291192,
        xPodReversed: true,
        yPodReversed: false,
        firmware: 'from a newer build',
      },
      future: { kept: [1, 2, 3] },
    };
    const saved = toDocument(fromDocument(document));
    expect(saved).toEqual(document);
    expect(Object.keys(saved)).toEqual(Object.keys(document));
  });

  it('adds a pinpoint the loader accepts, edits it, and removes it', () => {
    let state = fromDocument(example);
    expect(blockFields(state, 'pinpoint')).toBeNull();

    state = enablePinpoint(state);
    expect(toDocument(state).pinpoint).toEqual({
      name: 'pinpoint',
      xPodLeftMetres: 0.0,
      yPodForwardMetres: 0.0,
      ticksPerMm: PINPOINT_PODS[0].ticksPerMm,
      xPodReversed: false,
      yPodReversed: false,
    });
    expect(problems(state, 'example')).toEqual([]);
    // Enabling again keeps what is there.
    state = setBlockField(state, 'pinpoint', 'xPodLeftMetres', 0.12);
    expect(enablePinpoint(state)).toBe(state);

    state = setBlockName(state, 'pinpoint', 'odo');
    state = setBlockField(state, 'pinpoint', 'yPodForwardMetres', -0.04);
    state = setBlockField(state, 'pinpoint', 'ticksPerMm', PINPOINT_PODS[1].ticksPerMm);
    state = setBlockField(state, 'pinpoint', 'yPodReversed', true);
    const written = toDocument(state);
    expect(written.pinpoint).toEqual({
      name: 'odo',
      xPodLeftMetres: 0.12,
      yPodForwardMetres: -0.04,
      ticksPerMm: PINPOINT_PODS[1].ticksPerMm,
      xPodReversed: false,
      yPodReversed: true,
    });

    // Reloaded, it is the same pinpoint.
    expect(blockFields(fromDocument(written), 'pinpoint')).toEqual(written.pinpoint);

    state = disablePinpoint(state);
    expect('pinpoint' in toDocument(state)).toBe(false);
    expect(toDocument(state)).toEqual(example);
  });

  it('names a new pinpoint around a device that already has the name', () => {
    let state = addDevice(newRobot(), 'sensor');
    state = renameDevice(state, 'sensor', devicesOf(state, 'sensor')[0].id, 'pinpoint');
    state = enablePinpoint(state);
    expect(blockFields(state, 'pinpoint')?.name).toBe('pinpoint2');
    expect(problems(state, 'x')).toEqual([]);
  });

  it('puts the pinpoint in the hardwareMap namespace and checks its numbers', () => {
    let state = enablePinpoint(newRobot());
    state = setBlockName(state, 'pinpoint', 'FL');
    expect(problems(state, 'x')).toContain('"FL" names 2 devices');
    state = setBlockName(state, 'pinpoint', '');
    expect(problems(state, 'x')).toContain('a device has a blank name');
    state = setBlockName(state, 'pinpoint', 'odo');
    state = setBlockField(state, 'pinpoint', 'ticksPerMm', 0);
    state = setBlockField(state, 'pinpoint', 'xPodLeftMetres', null);
    expect(problems(state, 'x')).toEqual([
      'pinpoint: xPodLeftMetres must be a number',
      'pinpoint: ticksPerMm must be a positive number',
    ]);
    // A robot without one has no pinpoint name to collide with.
    expect(problems(disablePinpoint(state), 'x')).toEqual([]);
  });

  it('edits the webcam mount, keeps its other keys, and lets height fall back to the deck', () => {
    let state = fromDocument(example);
    state = setBlockField(state, 'camera', 'pitchDegrees', 20);
    state = setBlockField(state, 'camera', 'forwardMetres', -0.1);
    state = setBlockField(state, 'camera', 'framesPerSecond', 15);
    expect(toDocument(state).camera).toEqual({ ...example.camera, pitchDegrees: 20, forwardMetres: -0.1, framesPerSecond: 15 });

    state = setBlockField(state, 'camera', 'heightMetres', undefined);
    expect('heightMetres' in (toDocument(state).camera as object)).toBe(false);
    expect(problems(state, 'example')).toEqual([]);

    state = setBlockField(state, 'camera', 'heightMetres', 0);
    state = setBlockField(state, 'camera', 'rollDegrees', null);
    state = setBlockField(state, 'camera', 'framesPerSecond', -1);
    expect(problems(state, 'example')).toEqual([
      'webcam: rollDegrees must be a number',
      'webcam: heightMetres must be a positive number, or empty for the deck height',
      'webcam: framesPerSecond must be a positive number',
    ]);
  });

  it('edits a touch or colour sensor\'s volume and a distance sensor\'s ray', () => {
    let state = fromDocument(example);
    const [touch, color, range] = devicesOf(state, 'sensor');
    state = setDeviceVolumeField(state, 'sensor', touch.id, 'volume', 'forwardMetres', 0.3);
    state = setDeviceVolumeField(state, 'sensor', color.id, 'volume', 'tallMetres', 0.05);
    state = setDeviceField(state, 'sensor', range.id, 'yawDegrees', 90);
    const sensors = toDocument(state).sensors as Record<string, Record<string, unknown>>;
    expect(sensors.intakeTouch.volume).toEqual({ ...example.sensors.intakeTouch.volume, forwardMetres: 0.3 });
    expect(sensors.intakeColor.volume).toEqual({ ...example.sensors.intakeColor.volume, tallMetres: 0.05 });
    expect(sensors.frontRange).toEqual({ ...example.sensors.frontRange, yawDegrees: 90 });
    expect(problems(state, 'example')).toEqual([]);

    state = setDeviceVolumeField(state, 'sensor', touch.id, 'volume', 'widthMetres', 0);
    state = setDeviceField(state, 'sensor', range.id, 'pitchDegrees', null);
    expect(problems(state, 'example')).toEqual([
      'sensor "intakeTouch": volume.widthMetres must be a positive number',
      'sensor "frontRange": pitchDegrees must be a number',
    ]);
  });
});
