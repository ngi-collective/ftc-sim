/**
 * The robot description the config builder edits, as plain data with React left out.
 *
 * <p>The file on disk is {@code TeamCode/robot-config/<name>.json}, read by Java's {@code
 * RobotConfig}. That loader is the authority on what a valid robot is, and the server runs it on
 * every save, so this module does not try to be a second copy of it. It does two things the
 * loader cannot. It turns the file's name-keyed device maps into rows a person can add, rename and
 * delete, and it edits the blocks that describe one named device each: the IMU, the webcam and its
 * mount, and the goBILDA Pinpoint, plus the chassis's size and mass. And it keeps every key it does not edit, so loading a file and saving it untouched
 * writes back the same document: a chassis block, a pinpoint, a sweep volume or a field from a
 * newer build all survive a round trip through the page.</p>
 */

export type DeviceKind = 'motor' | 'servo' | 'sensor';

/** A JSON object whose keys this module does not claim to know all of. */
export type JsonObject = Record<string, unknown>;

/**
 * One device as a row. {@code name} is the map key in the file, which is the name an OpMode looks
 * the device up under. {@code fields} is everything else in the device's block, edited or not.
 */
export interface DeviceRow {
  /** Stable across renames, so React keeps a row's inputs while its name is being typed. */
  id: number;
  name: string;
  fields: JsonObject;
  /**
   * A motor's launcher block. Kept on the row, not looked up by name, so a launcher belongs to
   * its motor even while two rows briefly share a name during a rename.
   */
  launcher?: unknown;
}

export interface BuilderState {
  /** Every top-level key the builder does not turn into rows, kept as it was read. */
  document: JsonObject;
  motors: DeviceRow[];
  servos: DeviceRow[];
  sensors: DeviceRow[];
  /**
   * The file's top-level keys in the order it declared them, so a save writes them back in that
   * order: a pinpoint after the sensors stays after the sensors. Keys the page adds go last.
   */
  order?: string[];
}

/** The four wheels DriveModel needs, one motor each. */
const DRIVE_ROLES = ['frontLeft', 'frontRight', 'backLeft', 'backRight'] as const;

/** The motor roles the drive model knows. Anything else is a mechanism it leaves alone. */
export const MOTOR_ROLES = ['frontLeft', 'frontRight', 'backLeft', 'backRight', 'launcher', 'mechanism'] as const;

/** Spelt as {@code ServoConfig} spells them. */
export const SERVO_TYPES = ['positional', 'continuous'] as const;

/** Spelt as {@code SensorConfig.Kind} spells them, lower case, which is why it is not "colour". */
export const SENSOR_TYPES = ['touch', 'color', 'distance', 'voltage'] as const;

/** The map in the file each kind of row lives under. */
const SECTION: Record<DeviceKind, 'motors' | 'servos' | 'sensors'> = {
  motor: 'motors',
  servo: 'servos',
  sensor: 'sensors',
};

let nextId = 1;
function rowId(): number {
  return nextId++;
}

function isObject(value: unknown): value is JsonObject {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function rows(section: unknown): DeviceRow[] {
  if (!isObject(section)) return [];
  return Object.entries(section).map(([name, fields]) => ({
    id: rowId(),
    name,
    fields: isObject(fields) ? { ...fields } : {},
  }));
}

/**
 * A file's contents as rows.
 *
 * <p>Tolerant on purpose. The builder is also where someone opens a file that no longer loads in
 * order to fix it, so a missing or odd-shaped block becomes an empty list, not a refusal.</p>
 */
export function fromDocument(raw: unknown): BuilderState {
  const document: JsonObject = isObject(raw) ? { ...raw } : {};
  const state: BuilderState = {
    document,
    motors: rows(document.motors),
    servos: rows(document.servos),
    sensors: rows(document.sensors),
    order: Object.keys(document),
  };
  delete document.motors;
  delete document.servos;
  delete document.sensors;
  const launchers = document.launchers;
  delete document.launchers;
  if (isObject(launchers)) {
    for (const row of state.motors) {
      if (Object.hasOwn(launchers, row.name)) row.launcher = launchers[row.name];
    }
  }
  return state;
}

// fromEntries, not assignment: a device named "__proto__" must be a key, not a prototype.
function section(list: DeviceRow[]): JsonObject {
  return Object.fromEntries(list.map((row) => [row.name, row.fields]));
}

/**
 * The rows written back as the file's document.
 *
 * <p>Launchers are keyed by the motor that spins them, and the loader refuses a launcher whose key
 * is not a motor. They ride on their motor's row, so one whose motor was deleted goes with it,
 * and a renamed motor's launcher is written under the new name. Otherwise deleting a flywheel motor would turn into
 * a save error about a block the person never touched. Optional sections the robot has nothing
 * in are omitted, which is how the hand-written files say "none".</p>
 */
export function toDocument(state: BuilderState): JsonObject {
  const blocks: JsonObject = { ...state.document };
  blocks.motors = section(state.motors);
  const launchers = state.motors.filter((row) => row.launcher !== undefined);
  if (launchers.length > 0) {
    blocks.launchers = Object.fromEntries(launchers.map((row) => [row.name, row.launcher]));
  }
  if (state.servos.length > 0) blocks.servos = section(state.servos);
  if (state.sensors.length > 0) blocks.sensors = section(state.sensors);
  // The order the file was read in, then anything new. A new robot has no order of its own, so
  // it gets the hand-written files' one: version, name and the physical blocks; devices after.
  const out: JsonObject = {};
  for (const key of state.order ?? []) {
    if (key in blocks) out[key] = blocks[key];
  }
  for (const key of Object.keys(blocks)) {
    if (!(key in out)) out[key] = blocks[key];
  }
  return out;
}

/** The rows of one kind, for the code that does not care which. */
export function devicesOf(state: BuilderState, kind: DeviceKind): DeviceRow[] {
  return state[SECTION[kind]];
}

function withDevices(state: BuilderState, kind: DeviceKind, list: DeviceRow[]): BuilderState {
  return { ...state, [SECTION[kind]]: list };
}

/**
 * The fields a new device of this kind starts with: enough for the loader to accept it, so adding
 * a row and saving works on the first try. The numbers are a goBILDA 312 RPM motor and plausible
 * mounts near the front of an 18 in robot. They are a starting point to edit, not a guess at
 * this robot.
 */
export function defaultFields(kind: DeviceKind, type?: string): JsonObject {
  if (kind === 'motor') {
    return { role: 'mechanism', mirrored: false, rpm: 312.0, ticksPerRevolution: 537.7 };
  }
  if (kind === 'servo') return { type: type ?? 'positional' };
  return sensorFields(type ?? 'touch');
}

const VOLUME = {
  forwardMetres: 0.2,
  leftMetres: 0.0,
  heightMetres: 0.05,
  lengthMetres: 0.1,
  widthMetres: 0.1,
  tallMetres: 0.1,
};

/** What each sensor type has to declare. See {@code SensorConfig.from}. */
function sensorFields(type: string): JsonObject {
  switch (type) {
    case 'touch':
    case 'color':
      return { type, volume: { ...VOLUME } };
    case 'distance':
      return {
        type,
        forwardMetres: 0.2,
        leftMetres: 0.0,
        heightMetres: 0.05,
        yawDegrees: 0.0,
        pitchDegrees: 0.0,
        maxRangeMetres: 2.0,
      };
    default:
      return { type };
  }
}

/** A name not already taken in this list: {@code motor1}, {@code motor2}, ... */
export function freshName(list: DeviceRow[], kind: DeviceKind): string {
  const taken = new Set(list.map((row) => row.name));
  for (let n = 1; ; n++) {
    const candidate = `${kind}${n}`;
    if (!taken.has(candidate)) return candidate;
  }
}

export function addDevice(state: BuilderState, kind: DeviceKind): BuilderState {
  const list = devicesOf(state, kind);
  const row: DeviceRow = { id: rowId(), name: freshName(list, kind), fields: defaultFields(kind) };
  return withDevices(state, kind, [...list, row]);
}

export function removeDevice(state: BuilderState, kind: DeviceKind, id: number): BuilderState {
  return withDevices(
    state,
    kind,
    devicesOf(state, kind).filter((row) => row.id !== id),
  );
}

/** Renames a device. A motor's launcher rides on its row, so it follows. */
export function renameDevice(
  state: BuilderState,
  kind: DeviceKind,
  id: number,
  name: string,
): BuilderState {
  return withDevices(
    state,
    kind,
    devicesOf(state, kind).map((row) => (row.id === id ? { ...row, name } : row)),
  );
}

/** Sets one field of one device. */
export function setDeviceField(
  state: BuilderState,
  kind: DeviceKind,
  id: number,
  field: string,
  value: unknown,
): BuilderState {
  return withDevices(
    state,
    kind,
    devicesOf(state, kind).map((row) =>
      row.id === id ? { ...row, fields: { ...row.fields, [field]: value } } : row,
    ),
  );
}

/**
 * Changes a servo's or sensor's type.
 *
 * <p>A sensor's type decides which geometry it declares, so changing it swaps the fields for the
 * new type's starting set. A touch sensor's volume means nothing to a distance sensor, and the
 * loader would ask for a ray that was never there. A servo's sweep stays: it is valid for either
 * type.</p>
 */
export function setDeviceType(
  state: BuilderState,
  kind: DeviceKind,
  id: number,
  type: string,
): BuilderState {
  return withDevices(
    state,
    kind,
    devicesOf(state, kind).map((row) => {
      if (row.id !== id) return row;
      if (kind === 'sensor') return { ...row, fields: sensorFields(type) };
      return { ...row, fields: { ...row.fields, type } };
    }),
  );
}

/** Sets a top-level string the builder edits directly: the robot's name. */
export function setTopLevel(state: BuilderState, key: string, value: unknown): BuilderState {
  return { ...state, document: { ...state.document, [key]: value } };
}

/**
 * The top-level blocks that each describe one named device: the IMU, the webcam and the goBILDA
 * Pinpoint. There is one of each at most, so they are blocks rather than rows, and their {@code
 * name} shares the hardwareMap namespace with every motor, servo and sensor.
 */
export type DeviceBlock = 'imu' | 'camera' | 'pinpoint' | 'limelight';

/** A top-level block the page edits field by field: a device's, or the chassis's. */
export type Block = DeviceBlock | 'chassis';

/** Sets {@code name} inside a top-level block, which is how the IMU, camera and Pinpoint are named. */
export function setBlockName(state: BuilderState, block: DeviceBlock, name: string): BuilderState {
  return setBlockField(state, block, 'name', name);
}

export function blockName(state: BuilderState, block: DeviceBlock): string {
  const current = state.document[block];
  return isObject(current) && typeof current.name === 'string' ? current.name : '';
}

/** A top-level block's fields, or null when the file has no such block. */
export function blockFields(state: BuilderState, block: Block): JsonObject | null {
  const current = state.document[block];
  return isObject(current) ? current : null;
}

/**
 * Sets one field of a top-level block, keeping the rest of it, unknown keys included. {@code
 * undefined} removes the field, which is how an optional one (the camera's height) goes back to
 * its default.
 */
export function setBlockField(
  state: BuilderState,
  block: Block,
  field: string,
  value: unknown,
): BuilderState {
  const current = blockFields(state, block) ?? {};
  const next: JsonObject = { ...current, [field]: value };
  if (value === undefined) delete next[field];
  return setTopLevel(state, block, next);
}

/** goBILDA's pods in ticks per millimetre, as {@code PinpointMount} and the SDK driver declare them. */
export const PINPOINT_PODS = [
  { label: '4-Bar pod', ticksPerMm: 19.89436789 },
  { label: 'Swingarm pod', ticksPerMm: 13.26291192 },
] as const;

/**
 * A Pinpoint as {@code PinpointMount.centred} builds one: both pods on the tracking point, 4-Bar
 * pods, counting the way the driver calls forward. Every field the loader requires is present, so
 * enabling it and saving loads first time.
 */
export function defaultPinpoint(name = 'pinpoint'): JsonObject {
  return {
    name,
    xPodLeftMetres: 0.0,
    yPodForwardMetres: 0.0,
    ticksPerMm: PINPOINT_PODS[0].ticksPerMm,
    xPodReversed: false,
    yPodReversed: false,
  };
}

/**
 * Gives the robot a Pinpoint, named so that it does not collide with a device already there. A
 * robot that has one already keeps it.
 */
export function enablePinpoint(state: BuilderState): BuilderState {
  if (blockFields(state, 'pinpoint')) return state;
  const taken = new Set(deviceNames(state));
  let name = 'pinpoint';
  for (let n = 2; taken.has(name); n++) name = `pinpoint${n}`;
  return setTopLevel(state, 'pinpoint', defaultPinpoint(name));
}

/** Takes the Pinpoint off the robot: absent is how the file says "no dead-wheel odometry". */
export function disablePinpoint(state: BuilderState): BuilderState {
  const document = { ...state.document };
  delete document.pinpoint;
  return { ...state, document };
}

/**
 * Sets one field of a sensor's {@code volume} (touch and colour sensors watch a box), keeping the
 * rest of the box.
 */
export function setDeviceVolumeField(
  state: BuilderState,
  kind: DeviceKind,
  id: number,
  volumeKey: string,
  field: string,
  value: unknown,
): BuilderState {
  return withDevices(
    state,
    kind,
    devicesOf(state, kind).map((row) => {
      if (row.id !== id) return row;
      const volume = isObject(row.fields[volumeKey]) ? (row.fields[volumeKey] as JsonObject) : {};
      return { ...row, fields: { ...row.fields, [volumeKey]: { ...volume, [field]: value } } };
    }),
  );
}

/** Every name an OpMode can pass to hardwareMap.get, in the order the page shows them. */
function deviceNames(state: BuilderState): string[] {
  const names = [
    ...state.motors.map((row) => row.name),
    ...state.servos.map((row) => row.name),
    ...state.sensors.map((row) => row.name),
    blockName(state, 'imu'),
    blockName(state, 'camera'),
  ];
  if (blockFields(state, 'pinpoint')) names.push(blockName(state, 'pinpoint'));
  // Not edited on this page, but a device all the same: a second one of its name fails at INIT.
  if (blockFields(state, 'limelight')) names.push(blockName(state, 'limelight'));
  return names;
}

/** A volume's offsets may be anything finite; a box with a zero side contains nothing. */
export const VOLUME_OFFSETS = ['forwardMetres', 'leftMetres', 'heightMetres'] as const;
export const VOLUME_EXTENTS = ['lengthMetres', 'widthMetres', 'tallMetres'] as const;

/** A distance sensor is a point and a direction; see {@code SensorConfig.from}. */
export const DISTANCE_MOUNT = ['forwardMetres', 'leftMetres', 'heightMetres', 'yawDegrees', 'pitchDegrees'] as const;

/** The chassis box and its mass, every one required and positive; see {@code ChassisConfig.from}. */
export const CHASSIS_SIZE = [
  'widthMetres',
  'lengthMetres',
  'heightMetres',
  'deckHeightMetres',
  'massKilograms',
] as const;

/** The camera mount's required numbers; {@code heightMetres} is optional and defaults to the deck. */
export const CAMERA_MOUNT = ['forwardMetres', 'leftMetres', 'yawDegrees', 'pitchDegrees', 'rollDegrees'] as const;

function finite(value: unknown): boolean {
  return typeof value === 'number' && Number.isFinite(value);
}

function positive(value: unknown): boolean {
  return finite(value) && (value as number) > 0;
}

/** Names a file may have on the server; the same whitelist as {@code RobotConfigStore}. */
const FILE_NAME = /^[A-Za-z0-9][A-Za-z0-9 _-]{0,39}$/;

/**
 * What would stop a save, in words, before anything is sent.
 *
 * <p>Only the things a person can fix on this page and the server would otherwise report one at a
 * time: a bad file name, a blank or duplicate device name, a number that is not positive where the
 * loader insists on one. Everything else is left to the loader, whose message comes back on
 * save.</p>
 */
export function problems(state: BuilderState, fileName: string): string[] {
  const found: string[] = [];
  if (!FILE_NAME.test(fileName)) {
    found.push('file name: letters, digits, spaces, "-" or "_", up to 40 characters');
  } else if (fileName === 'field') {
    found.push('file name: "field" is the field description, not a robot');
  }
  if (typeof state.document.name !== 'string' || state.document.name.trim() === '') {
    found.push('robot name is blank');
  }
  if (state.motors.length === 0) found.push('a robot needs at least one motor');
  // The loader accepts a robot without them, but DriveModel refuses it at INIT, which is too late.
  for (const role of DRIVE_ROLES) {
    const count = state.motors.filter((row) => row.fields.role === role).length;
    if (count !== 1) found.push(`a mecanum drivetrain needs exactly one "${role}" motor, not ${count}`);
  }
  // One namespace for every device, as on a real hub: hardwareMap.get(name) cannot tell two
  // devices of the same name apart, whatever their kinds.
  const seen = new Map<string, number>();
  for (const name of deviceNames(state)) {
    seen.set(name, (seen.get(name) ?? 0) + 1);
  }
  for (const [name, count] of seen) {
    if (name.trim() === '') found.push('a device has a blank name');
    else if (count > 1) found.push(`"${name}" names ${count} devices`);
  }
  for (const row of state.motors) {
    for (const field of ['rpm', 'ticksPerRevolution']) {
      const value = row.fields[field];
      if (typeof value !== 'number' || !(value > 0)) {
        found.push(`motor "${row.name}": ${field} must be a positive number`);
      }
    }
  }
  for (const row of state.sensors) {
    const type = row.fields.type;
    if (type === 'distance') {
      for (const field of DISTANCE_MOUNT) {
        if (!finite(row.fields[field])) found.push(`sensor "${row.name}": ${field} must be a number`);
      }
      if (!positive(row.fields.maxRangeMetres)) {
        found.push(`sensor "${row.name}": maxRangeMetres must be a positive number`);
      }
    } else if (type === 'touch' || type === 'color') {
      const volume = isObject(row.fields.volume) ? row.fields.volume : {};
      for (const field of VOLUME_OFFSETS) {
        if (!finite(volume[field])) found.push(`sensor "${row.name}": volume.${field} must be a number`);
      }
      for (const field of VOLUME_EXTENTS) {
        if (!positive(volume[field])) {
          found.push(`sensor "${row.name}": volume.${field} must be a positive number`);
        }
      }
    }
  }
  const chassis = blockFields(state, 'chassis') ?? {};
  for (const field of CHASSIS_SIZE) {
    if (!positive(chassis[field])) found.push(`chassis: ${field} must be a positive number`);
  }
  const camera = blockFields(state, 'camera');
  if (camera) {
    for (const field of CAMERA_MOUNT) {
      if (!finite(camera[field])) found.push(`webcam: ${field} must be a number`);
    }
    if ('heightMetres' in camera && !positive(camera.heightMetres)) {
      found.push('webcam: heightMetres must be a positive number, or empty for the deck height');
    }
    if (!positive(camera.framesPerSecond)) found.push('webcam: framesPerSecond must be a positive number');
  }
  const pinpoint = blockFields(state, 'pinpoint');
  if (pinpoint) {
    for (const field of ['xPodLeftMetres', 'yPodForwardMetres']) {
      if (!finite(pinpoint[field])) found.push(`pinpoint: ${field} must be a number`);
    }
    if (!positive(pinpoint.ticksPerMm)) found.push('pinpoint: ticksPerMm must be a positive number');
    for (const field of ['xPodReversed', 'yPodReversed']) {
      if (typeof pinpoint[field] !== 'boolean') found.push(`pinpoint: ${field} must be true or false`);
    }
  }
  return found;
}

/**
 * A new robot: the example robot's physical blocks with one drivetrain's worth of motors. The
 * loader has no defaults, because a guessed wheel radius would make every distance a lie. So a
 * fresh document has to carry every block. These are the numbers from {@code example.json}, to be
 * edited in the file for anything the page does not show.
 */
export function newRobot(): BuilderState {
  const motor = (role: string, mirrored: boolean) => ({
    role,
    mirrored,
    rpm: 312.0,
    ticksPerRevolution: 537.7,
  });
  return fromDocument({
    version: 1,
    name: 'New robot',
    chassis: {
      widthMetres: 0.38,
      lengthMetres: 0.4,
      heightMetres: 0.05,
      deckHeightMetres: 0.105,
      massKilograms: 14.0,
    },
    drivetrain: {
      type: 'mecanum',
      wheelRadiusMetres: 0.048,
      gearRatio: 1.0,
      trackWidthMetres: 0.32,
      wheelBaseMetres: 0.29,
      strafeEfficiency: 0.8,
      gripCoefficient: 0.9,
    },
    imu: { name: 'imu' },
    camera: {
      name: 'Webcam 1',
      forwardMetres: 0.16,
      leftMetres: 0.0,
      heightMetres: 0.105,
      yawDegrees: 0.0,
      pitchDegrees: 35.0,
      rollDegrees: 0.0,
      framesPerSecond: 30.0,
    },
    motors: {
      FL: motor('frontLeft', true),
      FR: motor('frontRight', false),
      BL: motor('backLeft', true),
      BR: motor('backRight', false),
    },
  });
}
