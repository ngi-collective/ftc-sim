import { memo, useEffect, useMemo, useRef, useState } from 'react';
import { activeChip, button, chip, controlLabel, numberInput, railHeading, smallSelect } from '../ui';
import {
  CAMERA_MOUNT,
  CHASSIS_SIZE,
  DISTANCE_MOUNT,
  MOTOR_ROLES,
  PINPOINT_PODS,
  SENSOR_TYPES,
  SERVO_TYPES,
  VOLUME_EXTENTS,
  VOLUME_OFFSETS,
  STORAGE_DEVICES,
  addDevice,
  blockFields,
  blockName,
  devicesOf,
  disableIntake,
  disablePinpoint,
  disableStorage,
  enableIntake,
  enablePinpoint,
  enableStorage,
  fromDocument,
  intakeFields,
  newRobot,
  problems,
  removeDevice,
  renameDevice,
  setBlockField,
  setBlockName,
  setDeviceField,
  setDeviceType,
  setDeviceVolumeField,
  setIntakeField,
  setStorageDevice,
  setTopLevel,
  storageChoices,
  storageDevice,
  toDocument,
  type BuilderState,
  type DeviceKind,
  type DeviceRow,
} from './robotConfig';
import type { ConfigRecord, ConfigSetup } from '../protocol';

/**
 * The config builder: create a robot description, or open one from {@code robot-config/} and edit
 * its devices.
 *
 * <p>Devices only, deliberately. Motors, servos and sensors are what change between one build of a
 * robot and the next, and so are the singletons the file keeps as blocks of their own: the IMU,
 * the webcam and where it is mounted, the goBILDA Pinpoint and its pods, and the intake with the
 * storage behind it. A device's name is
 * what an OpMode asks {@code hardwareMap} for, so a misspelling here is the bug a driver hits at
 * INIT. The chassis's size and mass are here too, since a new robot is a new box. The
 * drivetrain's physics are numbers measured once and edited in the file. The page carries them
 * through untouched, along with every other block it does not draw, so a save never loses them.</p>
 *
 * <p>Nothing is written until {@code save}. The server then runs the simulator's own loader over
 * the document before it replaces the file, and a refusal comes back here with the loader's
 * reason. The robot that INIT builds next is therefore always one that loaded.</p>
 */
export interface ConfigBuilderProps {
  connected: boolean;
  /** Names on the server, and their directory; null before the server has said. */
  configs: { configs: string[]; directory: string } | null;
  loaded: ConfigRecord | null;
  saved: { name: string; path: string } | null;
  error: string | null;
  /** The file the address bar names, or null for a new robot. */
  configName: string | null;
  /**
   * The robot config the server is waiting for before it can simulate anything, or null when it
   * has a robot. While set, a new robot is offered under that name, and the page says why.
   */
  setup?: ConfigSetup | null;
  onOpen: (name: string | null) => void;
  onLoad: (name: string) => void;
  onSave: (name: string, config: unknown) => void;
  /** Reports whether there are edits that no save has written, for the leave-page guard. */
  onDirtyChange: (dirty: boolean) => void;
}

export const ConfigBuilder = memo(function ConfigBuilder({
  connected,
  configs,
  loaded,
  saved,
  error,
  configName,
  setup = null,
  onOpen,
  onLoad,
  onSave,
  onDirtyChange,
}: ConfigBuilderProps) {
  const [state, setState] = useState<BuilderState>(newRobot);
  const [fileName, setFileName] = useState(configName ?? '');
  // The document as last loaded or saved, so "unsaved" means "differs from disk" rather than
  // "someone typed", and typing a value back to what it was clears the mark.
  const [baseline, setBaseline] = useState<string>(() => JSON.stringify(toDocument(state)));
  const pendingSave = useRef<string | null>(null);
  // The file whose document is on screen, null for a new robot. Until it matches the address bar
  // the page still shows the default or the previous file, and saving that would overwrite the
  // file being opened, so save waits.
  const [shownName, setShownName] = useState<string | null>(null);
  const loading = shownName !== configName;
  const handledLoad = useRef<ConfigRecord | null>(null);
  const seenError = useRef(error);

  const document = useMemo(() => toDocument(state), [state]);
  const serialised = useMemo(() => JSON.stringify(document), [document]);
  const dirty = serialised !== baseline;
  const issues = useMemo(() => problems(state, fileName), [state, fileName]);

  const dirtyRef = useRef(dirty);
  dirtyRef.current = dirty;
  useEffect(() => onDirtyChange(dirty), [dirty, onDirtyChange]);
  // Leaving the tab is not leaving the page, so this only clears the mark when unmounting.
  useEffect(() => () => onDirtyChange(false), [onDirtyChange]);

  // Ask for the file the address bar names, once per name and once connected.
  useEffect(() => {
    if (connected && configName) onLoad(configName);
  }, [connected, configName, onLoad]);

  // A new-robot address resets the page; a named one waits for its config/data.
  useEffect(() => {
    if (configName !== null) return;
    const fresh = newRobot();
    setState(fresh);
    setFileName('');
    setBaseline(JSON.stringify(toDocument(fresh)));
    setShownName(null);
  }, [configName]);

  // A server waiting for its robot config only starts once that exact file is saved, so a new
  // robot is offered under that name rather than a blank one. Never over a name someone typed.
  const setupName = setup?.name ?? null;
  useEffect(() => {
    if (configName === null && setupName !== null) {
      setFileName((typed) => (typed === '' ? setupName : typed));
    }
  }, [configName, setupName]);

  // Adopt a loaded file, but only the one the address bar asked for. Another browser's load reply
  // never arrives here (replies go to the asker), but a slow reply for a file this page has since
  // moved off would otherwise overwrite the one being edited. A reconnect asks again for the file
  // already open; that reply must not throw away edits nobody chose to discard.
  useEffect(() => {
    if (!loaded || loaded.name !== configName || handledLoad.current === loaded) return;
    handledLoad.current = loaded;
    if (loaded.name === shownName && dirtyRef.current) return;
    const next = fromDocument(loaded.config);
    setState(next);
    setFileName(loaded.name);
    setBaseline(JSON.stringify(toDocument(next)));
    setShownName(loaded.name);
  }, [loaded, configName, shownName]);

  // A load that fails (no such file yet, or one that will not parse) leaves the previous document
  // on screen; start a new robot under the requested name rather than offer that one for saving.
  useEffect(() => {
    if (error === seenError.current) return;
    seenError.current = error;
    if (!error || configName === null || shownName === configName) return;
    const fresh = newRobot();
    setState(fresh);
    setFileName(configName);
    setBaseline(JSON.stringify(toDocument(fresh)));
    setShownName(configName);
  }, [error, configName, shownName]);

  // A save landed: what was sent is now what is on disk.
  useEffect(() => {
    if (!saved || pendingSave.current === null) return;
    setBaseline(pendingSave.current);
    pendingSave.current = null;
    // What is on screen is that file now; no need to wait for it to load back.
    setShownName(saved.name);
    if (saved.name !== configName) onOpen(saved.name);
  }, [saved, configName, onOpen]);

  useEffect(() => {
    if (error) pendingSave.current = null;
  }, [error]);

  const save = () => {
    pendingSave.current = serialised;
    onSave(fileName, document);
  };

  const confirmDiscard = () =>
    !dirty || window.confirm('This robot has unsaved changes. Discard them?');

  const exists = configs?.configs.includes(fileName) ?? false;
  const overwriting = exists && fileName !== configName;

  return (
    <div style={page}>
      <div style={toolbar}>
        <span style={controlLabel}>ROBOT CONFIG</span>
        <select
          value={configName ?? ''}
          onChange={(event) => {
            if (!confirmDiscard()) return;
            onOpen(event.target.value === '' ? null : event.target.value);
          }}
          style={smallSelect}
          title="Open a robot description from the server's robot-config directory."
        >
          <option value="">new robot</option>
          {configName && !configs?.configs.includes(configName) && (
            <option value={configName}>{configName}</option>
          )}
          {configs?.configs.map((name) => (
            <option key={name} value={name}>
              {name}
            </option>
          ))}
        </select>
        <label style={{ ...controlLabel, display: 'flex', alignItems: 'center', gap: 4 }}>
          FILE
          <input
            aria-label="file name"
            value={fileName}
            onChange={(event) => setFileName(event.target.value)}
            placeholder="my-robot"
            style={{ ...numberInput, width: 140 }}
          />
          <span style={{ color: '#5f7a5f' }}>.json</span>
        </label>
        <button
          style={button}
          onClick={save}
          disabled={!connected || loading || issues.length > 0}
          title={
            loading
              ? `loading ${configName}.json`
              : issues.length > 0
              ? issues.join('\n')
              : 'Checked by the simulator\u2019s own loader, then written to robot-config/. ' +
                'The next INIT of a robot that reads this file drives from it.'
          }
        >
          save
        </button>
        {dirty && <span style={unsavedMark}>unsaved</span>}
        {overwriting && <span style={unsavedMark}>replaces {fileName}.json</span>}
        {!connected && <span style={{ color: '#888' }}>disconnected</span>}
      </div>

      {setup && (
        <div style={warnBar} role="status">
          No robot to simulate yet: {setup.problem}
          {'\n'}Save a robot as &quot;{setup.name}&quot; to start the simulation.
        </div>
      )}
      {error && <div style={errorBar}>{error}</div>}
      {!error && saved && !dirty && saved.name === fileName && (
        <div style={noteBar}>wrote {saved.path} — commit it</div>
      )}
      {issues.length > 0 && (
        <div style={warnBar}>
          {issues.map((issue) => (
            <div key={issue}>{issue}</div>
          ))}
        </div>
      )}

      <div style={body}>
        <section style={card}>
          <div style={railHeading}>robot</div>
          <Field label="name">
            <input
              aria-label="robot name"
              value={typeof state.document.name === 'string' ? state.document.name : ''}
              onChange={(event) => setState((s) => setTopLevel(s, 'name', event.target.value))}
              style={{ ...numberInput, width: 180 }}
            />
          </Field>
          <Field label="imu">
            <input
              aria-label="imu name"
              value={blockName(state, 'imu')}
              onChange={(event) => setState((s) => setBlockName(s, 'imu', event.target.value))}
              style={{ ...numberInput, width: 180 }}
            />
          </Field>
          <div style={{ color: '#5f7a5f', marginTop: 8, lineHeight: 1.5 }}>
            Drivetrain and launcher numbers are kept as they are in the file. Edit them there.
          </div>
        </section>

        <ChassisSection chassis={blockFields(state, 'chassis')} setState={setState} />
        <CameraSection camera={blockFields(state, 'camera')} setState={setState} />
        <PinpointSection pinpoint={blockFields(state, 'pinpoint')} setState={setState} />

        <IntakeSection state={state} setState={setState} />

        <DeviceSection
          kind="motor"
          title="motors"
          rows={devicesOf(state, 'motor')}
          setState={setState}
        />
        <DeviceSection kind="servo" title="servos" rows={devicesOf(state, 'servo')} setState={setState} />
        <DeviceSection kind="sensor" title="sensors" rows={devicesOf(state, 'sensor')} setState={setState} />
      </div>
      {configs && (
        <div style={{ color: '#5f7a5f', padding: '6px 16px', fontSize: 11 }}>
          files live in {configs.directory}
        </div>
      )}
    </div>
  );
});

function Field({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <label style={fieldRow}>
      <span style={fieldLabel}>{label}</span>
      {children}
    </label>
  );
}

type SetState = React.Dispatch<React.SetStateAction<BuilderState>>;

function DeviceSection({
  kind,
  title,
  rows,
  setState,
}: {
  kind: DeviceKind;
  title: string;
  rows: DeviceRow[];
  setState: SetState;
}) {
  return (
    <section style={card} aria-label={title}>
      <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 8 }}>
        <span style={{ ...railHeading, margin: 0 }}>{title}</span>
        <button style={chip} onClick={() => setState((s) => addDevice(s, kind))}>
          + add {kind}
        </button>
      </div>
      {rows.length === 0 && <div style={{ color: '#555' }}>none</div>}
      {rows.map((row) => (
        <DeviceEditor
          key={row.id}
          kind={kind}
          row={row}
          setState={setState}
          launcher={row.launcher !== undefined}
        />
      ))}
    </section>
  );
}

function DeviceEditor({
  kind,
  row,
  setState,
  launcher,
}: {
  kind: DeviceKind;
  row: DeviceRow;
  setState: SetState;
  launcher: boolean;
}) {
  const set = (field: string, value: unknown) =>
    setState((s) => setDeviceField(s, kind, row.id, field, value));
  const type = typeof row.fields.type === 'string' ? row.fields.type : '';
  return (
    <div style={deviceRow} data-device={row.name}>
      <input
        aria-label={`${kind} name`}
        value={row.name}
        onChange={(event) => setState((s) => renameDevice(s, kind, row.id, event.target.value))}
        style={{ ...numberInput, width: 110 }}
        title="The name the OpMode passes to hardwareMap.get."
      />
      {kind === 'motor' && (
        <>
          <select
            aria-label="role"
            value={String(row.fields.role ?? '')}
            onChange={(event) => set('role', event.target.value)}
            style={smallSelect}
            title="What the drive model does with it. Anything but a wheel is left to the OpMode."
          >
            {[...MOTOR_ROLES, ...(MOTOR_ROLES.includes(row.fields.role as never) ? [] : [String(row.fields.role ?? '')])].map(
              (role) => (
                <option key={role} value={role}>
                  {role || '(none)'}
                </option>
              ),
            )}
          </select>
          <NumberField label="rpm" value={row.fields.rpm} onChange={(v) => set('rpm', v)} />
          <NumberField
            label="ticks/rev"
            value={row.fields.ticksPerRevolution}
            onChange={(v) => set('ticksPerRevolution', v)}
          />
          <button
            style={row.fields.mirrored === true ? activeChip : chip}
            onClick={() => set('mirrored', row.fields.mirrored !== true)}
            title={
              'Bolted on facing the other way, so positive power drives its wheel backwards. ' +
              'A fact about the robot, not the REVERSE an OpMode sets to compensate.'
            }
          >
            mirrored
          </button>
          {launcher && <span style={{ color: '#5f7a5f' }}>spins a launcher</span>}
        </>
      )}
      {kind === 'servo' && (
        <>
          <select
            aria-label="servo type"
            value={type}
            onChange={(event) => setState((s) => setDeviceType(s, kind, row.id, event.target.value))}
            style={smallSelect}
          >
            {SERVO_TYPES.map((t) => (
              <option key={t} value={t}>
                {t}
              </option>
            ))}
          </select>
          {row.fields.sweep !== undefined && (
            <NumberField
              label="surface m/s"
              value={row.fields.surfaceMetresPerSecond}
              onChange={(v) => set('surfaceMetresPerSecond', v)}
            />
          )}
        </>
      )}
      {kind === 'sensor' && (
        <>
          <select
            aria-label="sensor type"
            value={type}
            onChange={(event) => setState((s) => setDeviceType(s, kind, row.id, event.target.value))}
            style={smallSelect}
          >
            {SENSOR_TYPES.map((t) => (
              <option key={t} value={t}>
                {t}
              </option>
            ))}
          </select>
          {type === 'distance' && (
            <NumberField
              label="range m"
              value={row.fields.maxRangeMetres}
              onChange={(v) => set('maxRangeMetres', v)}
            />
          )}
        </>
      )}
      {kind === 'sensor' && type === 'distance' && (
        <div style={geometryRow} title="Where the ray starts, from the robot's centre and the floor, and where it points.">
          {DISTANCE_MOUNT.map((field) => (
            <NumberField
              key={field}
              label={MOUNT_LABEL[field]}
              value={row.fields[field]}
              onChange={(v) => set(field, v)}
            />
          ))}
        </div>
      )}
      {kind === 'sensor' && (type === 'touch' || type === 'color') && (
        <div style={geometryRow} title="The box the sensor watches: its centre from the robot's centre and the floor, and its size.">
          <span style={{ color: '#5f7a5f', fontSize: 11 }}>volume</span>
          {[...VOLUME_OFFSETS, ...VOLUME_EXTENTS].map((field) => (
            <NumberField
              key={field}
              label={MOUNT_LABEL[field]}
              value={volumeOf(row)[field]}
              onChange={(v) => setState((s) => setDeviceVolumeField(s, kind, row.id, 'volume', field, v))}
            />
          ))}
        </div>
      )}
      <button
        style={{ ...chip, marginLeft: 'auto' }}
        onClick={() => setState((s) => removeDevice(s, kind, row.id))}
        aria-label={`remove ${row.name}`}
      >
        remove
      </button>
    </div>
  );
}

function volumeOf(row: DeviceRow): Record<string, unknown> {
  const volume = row.fields.volume;
  return typeof volume === 'object' && volume !== null ? (volume as Record<string, unknown>) : {};
}

/** Short labels for the mount fields, which double as the inputs' accessible names. */
const MOUNT_LABEL: Record<string, string> = {
  forwardMetres: 'fwd m',
  leftMetres: 'left m',
  heightMetres: 'height m',
  lengthMetres: 'length m',
  widthMetres: 'width m',
  tallMetres: 'tall m',
  yawDegrees: 'yaw °',
  pitchDegrees: 'pitch °',
  rollDegrees: 'roll °',
};

const CHASSIS_LABEL: Record<(typeof CHASSIS_SIZE)[number], string> = {
  widthMetres: 'width m',
  lengthMetres: 'length m',
  heightMetres: 'height m',
  deckHeightMetres: 'deck m',
  massKilograms: 'mass kg',
};

/**
 * The chassis box: the footprint it collides with, how tall the frame is, how high the deck sits
 * (where a camera with no height of its own is mounted), and what it weighs.
 */
function ChassisSection({ chassis, setState }: { chassis: Record<string, unknown> | null; setState: SetState }) {
  const fields = chassis ?? {};
  return (
    <section style={card} aria-label="chassis">
      <div style={railHeading}>chassis</div>
      <div style={geometryRow} title="Width is side to side, length front to back. A legal robot starts inside 18 in (0.4572 m).">
        {CHASSIS_SIZE.map((field) => (
          <NumberField
            key={field}
            label={CHASSIS_LABEL[field]}
            value={fields[field]}
            onChange={(v) => setState((s) => setBlockField(s, 'chassis', field, v))}
          />
        ))}
      </div>
    </section>
  );
}

/**
 * The webcam: what it is configured under, where it is bolted and how fast it streams. Height may
 * be left empty, which the loader reads as "on the chassis deck".
 */
function CameraSection({ camera, setState }: { camera: Record<string, unknown> | null; setState: SetState }) {
  const fields = camera ?? {};
  const set = (field: string, value: unknown) => setState((s) => setBlockField(s, 'camera', field, value));
  return (
    <section style={card} aria-label="webcam">
      <div style={railHeading}>webcam</div>
      <Field label="name">
        <input
          aria-label="camera name"
          value={typeof fields.name === 'string' ? fields.name : ''}
          onChange={(event) => setState((s) => setBlockName(s, 'camera', event.target.value))}
          style={{ ...numberInput, width: 180 }}
        />
      </Field>
      <div style={geometryRow} title="From the robot's centre: forward, to the left, above the floor.">
        {CAMERA_MOUNT.slice(0, 2).map((field) => (
          <NumberField key={field} label={MOUNT_LABEL[field]} value={fields[field]} onChange={(v) => set(field, v)} />
        ))}
        <NumberField
          label={MOUNT_LABEL.heightMetres}
          value={fields.heightMetres}
          placeholder="deck"
          onChange={(v) => set('heightMetres', v === null ? undefined : v)}
        />
      </div>
      <div style={geometryRow} title="Which way it is aimed: yaw left, pitch down, roll.">
        {CAMERA_MOUNT.slice(2).map((field) => (
          <NumberField key={field} label={MOUNT_LABEL[field]} value={fields[field]} onChange={(v) => set(field, v)} />
        ))}
        <NumberField label="fps" value={fields.framesPerSecond} onChange={(v) => set('framesPerSecond', v)} />
      </div>
      <div style={{ color: '#5f7a5f', marginTop: 6 }}>The camera can also be aimed live from the scene view.</div>
    </section>
  );
}

/**
 * The goBILDA Pinpoint, if the robot has one: its name, where its two pods sit, which pods they
 * are and which way they count. Offsets follow the Pinpoint's own convention, which is what makes
 * the numbers here the same ones a team types into {@code setOffsets}.
 */
function PinpointSection({ pinpoint, setState }: { pinpoint: Record<string, unknown> | null; setState: SetState }) {
  const set = (field: string, value: unknown) => setState((s) => setBlockField(s, 'pinpoint', field, value));
  const ticks = pinpoint?.ticksPerMm;
  const pod = PINPOINT_PODS.find((p) => p.ticksPerMm === ticks);
  return (
    <section style={card} aria-label="pinpoint">
      <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 8 }}>
        <span style={{ ...railHeading, margin: 0 }}>pinpoint</span>
        {pinpoint ? (
          <button style={{ ...chip, marginLeft: 'auto' }} onClick={() => setState(disablePinpoint)}>
            remove pinpoint
          </button>
        ) : (
          <button style={chip} onClick={() => setState(enablePinpoint)}>
            + add pinpoint
          </button>
        )}
      </div>
      {!pinpoint && <div style={{ color: '#555' }}>none: no dead-wheel odometry</div>}
      {pinpoint && (
        <>
          <Field label="name">
            <input
              aria-label="pinpoint name"
              value={typeof pinpoint.name === 'string' ? pinpoint.name : ''}
              onChange={(event) => setState((s) => setBlockName(s, 'pinpoint', event.target.value))}
              style={{ ...numberInput, width: 180 }}
              title="The name the OpMode passes to hardwareMap.get(GoBildaPinpointDriver.class, ...)."
            />
          </Field>
          <div
            style={geometryRow}
            title={
              'Pod offsets from the tracking point, as the Pinpoint takes them: the X (forward) pod is ' +
              'measured to the left, the Y (strafe) pod forward.'
            }
          >
            <NumberField label="x pod left m" value={pinpoint.xPodLeftMetres} onChange={(v) => set('xPodLeftMetres', v)} />
            <NumberField
              label="y pod fwd m"
              value={pinpoint.yPodForwardMetres}
              onChange={(v) => set('yPodForwardMetres', v)}
            />
          </div>
          <div style={geometryRow}>
            <select
              aria-label="pod type"
              value={pod ? pod.label : 'custom'}
              onChange={(event) => {
                const chosen = PINPOINT_PODS.find((p) => p.label === event.target.value);
                if (chosen) set('ticksPerMm', chosen.ticksPerMm);
              }}
              style={smallSelect}
              title="Which goBILDA pod, which decides how many encoder ticks a millimetre is."
            >
              {PINPOINT_PODS.map((p) => (
                <option key={p.label} value={p.label}>
                  {p.label}
                </option>
              ))}
              <option value="custom">custom</option>
            </select>
            <NumberField label="ticks/mm" value={ticks} onChange={(v) => set('ticksPerMm', v)} />
            <button
              style={pinpoint.xPodReversed === true ? activeChip : chip}
              onClick={() => set('xPodReversed', pinpoint.xPodReversed !== true)}
              title="The X pod counts down when the robot drives forward."
            >
              x reversed
            </button>
            <button
              style={pinpoint.yPodReversed === true ? activeChip : chip}
              onClick={() => set('yPodReversed', pinpoint.yPodReversed !== true)}
              title="The Y pod counts down when the robot strafes left."
            >
              y reversed
            </button>
          </div>
        </>
      )}
    </section>
  );
}

const STORAGE_LABEL = { intakeDevice: 'intake', feederDevice: 'feeder', launcher: 'launcher' };

const STORAGE_TITLE = {
  intakeDevice: 'Balls are collected only while this runs inward.',
  feederDevice: 'Sends the balls it holds to the launcher, one at a time, while it runs forward.',
  launcher: 'The motor whose launcher the balls are fed to.',
};

/**
 * The intake: the box that takes balls off the field and, if the robot keeps them, the storage
 * behind it. See {@code docs/adr/0010-held-balls-leave-the-world.md}.
 */
function IntakeSection({ state, setState }: { state: BuilderState; setState: SetState }) {
  const intake = blockFields(state, 'intake');
  const mouth = intakeFields(state, 'mouth') ?? {};
  const storage = intakeFields(state, 'storage');
  const canStore = storageChoices(state, 'launcher').length > 0;
  return (
    <section style={card} aria-label="intake">
      <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 8 }}>
        <span style={{ ...railHeading, margin: 0 }}>intake</span>
        {intake ? (
          <button style={{ ...chip, marginLeft: 'auto' }} onClick={() => setState(disableIntake)}>
            remove intake
          </button>
        ) : (
          <button style={chip} onClick={() => setState(enableIntake)}>
            + add intake
          </button>
        )}
      </div>
      {!intake && <div style={{ color: '#555' }}>none: the robot collects no balls</div>}
      {intake && (
        <div
          style={geometryRow}
          title="The box that collects any ball reaching into it: its centre from the robot's centre and the floor, and its size."
        >
          <span style={{ color: '#5f7a5f', fontSize: 11 }}>mouth</span>
          {[...VOLUME_OFFSETS, ...VOLUME_EXTENTS].map((field) => (
            <NumberField
              key={field}
              label={MOUNT_LABEL[field]}
              value={mouth[field]}
              onChange={(v) => setState((s) => setIntakeField(s, 'mouth', field, v))}
            />
          ))}
        </div>
      )}
      {intake && !storage && (
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginTop: 6 }}>
          <button style={chip} disabled={!canStore} onClick={() => setState(enableStorage)}>
            + add storage
          </button>
          <span style={{ color: '#5f7a5f' }}>
            {canStore
              ? 'without it, collected balls are gone for good'
              : 'storage feeds a launcher, and this robot has none; add a launchers block to the file first'}
          </span>
        </div>
      )}
      {storage && (
        <>
          <div style={geometryRow}>
            {STORAGE_DEVICES.map((field) => {
              const chosen = storageDevice(state, field);
              const choices = storageChoices(state, field);
              if (chosen && !choices.includes(chosen)) choices.push(chosen);
              return (
                <label key={field} style={{ color: '#5f7a5f', fontSize: 11 }} title={STORAGE_TITLE[field]}>
                  {STORAGE_LABEL[field]}{' '}
                  <select
                    aria-label={`storage ${STORAGE_LABEL[field]}`}
                    value={chosen?.id ?? ''}
                    onChange={(event) => {
                      const id = Number(event.target.value);
                      setState((s) => setStorageDevice(s, field, id));
                    }}
                    style={smallSelect}
                  >
                    {!chosen && (
                      <option value="" disabled>
                        (choose)
                      </option>
                    )}
                    {choices.map((row) => (
                      <option key={row.id} value={row.id}>
                        {row.name}
                      </option>
                    ))}
                  </select>
                </label>
              );
            })}
          </div>
          <div style={geometryRow}>
            <NumberField
              label="holds"
              value={storage.capacity}
              placeholder="4"
              onChange={(v) => setState((s) => setIntakeField(s, 'storage', 'capacity', v === null ? undefined : v))}
            />
            <NumberField
              label="s per ball"
              value={storage.secondsPerBall}
              onChange={(v) => setState((s) => setIntakeField(s, 'storage', 'secondsPerBall', v))}
            />
            <button style={{ ...chip, marginLeft: 'auto' }} onClick={() => setState(disableStorage)}>
              remove storage
            </button>
          </div>
        </>
      )}
    </section>
  );
}

/**
 * A number input that lets a person type through states that are not numbers yet ("", "-", "3.")
 * and hands the document a number once there is one. An empty box is sent as null, which the page's
 * own check and the loader both refuse, rather than as a silent zero.
 */
function NumberField({
  label,
  value,
  onChange,
  placeholder,
}: {
  label: string;
  value: unknown;
  onChange: (value: number | null) => void;
  placeholder?: string;
}) {
  const [text, setText] = useState(typeof value === 'number' ? String(value) : '');
  // What this field last reported. A value equal to it came from the typing, so the text stays
  // as typed: "-", "3." and "1e" are on their way to a number. Until then they are reported as
  // NaN, not null, so validation holds save back instead of reading them as "left empty".
  const emitted = useRef<unknown>(value);
  useEffect(() => {
    if (Object.is(value, emitted.current) || (value === undefined && emitted.current === null)) return;
    emitted.current = value;
    setText(typeof value === 'number' ? String(value) : '');
  }, [value]);
  return (
    <label style={{ display: 'flex', alignItems: 'center', gap: 3, color: '#5f7a5f', fontSize: 11 }}>
      {label}
      <input
        aria-label={label}
        inputMode="decimal"
        value={text}
        placeholder={placeholder}
        onChange={(event) => {
          setText(event.target.value);
          const parsed = event.target.value.trim() === '' ? null : Number(event.target.value);
          emitted.current = parsed;
          onChange(parsed);
        }}
        style={numberInput}
      />
    </label>
  );
}

const page: React.CSSProperties = { flex: 1, display: 'flex', flexDirection: 'column', minHeight: 0 };

const toolbar: React.CSSProperties = {
  display: 'flex',
  alignItems: 'center',
  gap: 8,
  padding: '5px 12px',
  borderBottom: '1px solid #1e2a1e',
  fontSize: 12,
};

const body: React.CSSProperties = {
  flex: 1,
  overflowY: 'auto',
  padding: 16,
  display: 'grid',
  gridTemplateColumns: 'repeat(auto-fill, minmax(460px, 1fr))',
  gap: 12,
  alignContent: 'start',
  fontSize: 12,
};

const card: React.CSSProperties = {
  border: '1px solid #1e2a1e',
  padding: 12,
  background: '#0d1410',
};

const deviceRow: React.CSSProperties = {
  display: 'flex',
  flexWrap: 'wrap',
  alignItems: 'center',
  gap: 6,
  marginBottom: 6,
  color: '#9fd89f',
};

/** A second line under a device, for its mount: wraps with the row, starts on its own line. */
const geometryRow: React.CSSProperties = {
  display: 'flex',
  flexWrap: 'wrap',
  alignItems: 'center',
  gap: 6,
  flexBasis: '100%',
  margin: '2px 0 4px',
};

const fieldRow: React.CSSProperties = { display: 'flex', alignItems: 'center', gap: 8, marginBottom: 6 };

const fieldLabel: React.CSSProperties = { ...controlLabel, width: 60 };

const unsavedMark: React.CSSProperties = { color: '#d8d84a', fontSize: 11 };

const errorBar: React.CSSProperties = {
  background: '#2a1313',
  color: '#ff9f9f',
  padding: '6px 12px',
  fontSize: 12,
  whiteSpace: 'pre-wrap',
};

const warnBar: React.CSSProperties = {
  background: '#26240f',
  color: '#e8e08a',
  padding: '6px 12px',
  fontSize: 12,
  whiteSpace: 'pre-wrap',
};

const noteBar: React.CSSProperties = { color: '#7fbf7f', padding: '6px 12px', fontSize: 12 };

