// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { RobotConfigList } from './protocol';

/**
 * Where the page lands at startup, decided by whether the server has a robot config.
 *
 * <p>The whole App, with the socket hook replaced by a dashboard this test controls and the 3D
 * view by a marker (WebGL is not what is under test). What is asserted is the address bar and
 * which page is showing, which is what a person launching the sim sees.</p>
 */
declare global {
  var IS_REACT_ACT_ENVIRONMENT: boolean;
}
globalThis.IS_REACT_ACT_ENVIRONMENT = true;

const state: { robotConfigs: RobotConfigList | null } = { robotConfigs: null };

vi.mock('./scene/View3D', () => ({ View3D: () => <div data-testid="scene">field</div> }));
// Stable across renders, as the real hook's callbacks are: effects keyed on them must not refire.
const noop = () => {};
const stable = {
  connected: true,
  opModes: [],
  status: { opMode: null, state: 'STOPPED', failure: null },
  telemetry: null,
  devices: [],
  error: null,
  simConfig: null,
  simStatus: { multiplier: 1, paused: false, alliance: 'red' },
  simScore: null,
  simScenarios: null,
  cameraStream: null,
  cameraMount: null,
  pose: null,
  loadedRobotConfig: null,
  savedRobotConfig: null,
  robotConfigError: null,
  sendGamepad: noop,
  setAlliance: noop,
  setSimTime: noop,
  stepSim: noop,
  loadScenario: noop,
  placeRobot: noop,
  init: noop,
  start: noop,
  stop: noop,
  loadRobotConfig: noop,
  saveRobotConfig: noop,
  overrideBehavior: noop,
  resetBehavior: noop,
};
vi.mock('./useDashboard', () => ({
  useDashboard: () => ({ ...stable, robotConfigs: state.robotConfigs }),
}));

const { App } = await import('./App');

const host = document.createElement('div');
document.body.append(host);
const root = createRoot(host);

function list(setup: RobotConfigList['setup'], configs: string[] = []): RobotConfigList {
  return { configs, directory: '/team/robot-config', setup };
}

function render(): void {
  act(() => root.render(<App />));
}

const showingBuilder = () => host.textContent?.includes('ROBOT CONFIG') ?? false;
const showingScene = () => host.querySelector('[data-testid="scene"]') !== null;

beforeEach(() => {
  window.history.replaceState(null, '', '/');
  state.robotConfigs = null;
});

afterEach(() => {
  act(() => root.render(null));
});

describe('startup', () => {
  it('lands on the config builder when the server has no robot config', () => {
    render();
    state.robotConfigs = list({ name: 'example', problem: 'no robot configuration at x' });
    render();
    expect(window.location.pathname).toBe('/config');
    expect(showingBuilder()).toBe(true);
    expect(showingScene()).toBe(false);
  });

  it('lands on the builder for a malformed config too, which the server reports as absent', () => {
    state.robotConfigs = list({ name: 'example', problem: 'example.json: missing "chassis"' }, [
      'example',
    ]);
    render();
    expect(window.location.pathname).toBe('/config');
    expect(host.textContent).toContain('missing "chassis"');
  });

  it('proceeds to the normal start screen once a save gives the server a robot', () => {
    state.robotConfigs = list({ name: 'example', problem: 'none' });
    render();
    expect(window.location.pathname).toBe('/config');

    // What the server broadcasts after the save: the list, with the wait over.
    state.robotConfigs = list(null, ['example']);
    render();
    expect(window.location.pathname).toBe('/');
    expect(showingScene()).toBe(true);
  });

  it('goes straight to the normal start screen when a valid config exists, as before', () => {
    render();
    expect(showingScene()).toBe(true);
    state.robotConfigs = list(null, ['example']);
    render();
    expect(window.location.pathname).toBe('/');
    expect(showingScene()).toBe(true);
  });

  it('leaves a directly opened builder alone when there is a robot config', () => {
    window.history.replaceState(null, '', '/config/example');
    state.robotConfigs = list(null, ['example']);
    render();
    expect(window.location.pathname).toBe('/config/example');
    expect(showingBuilder()).toBe(true);
  });
});
