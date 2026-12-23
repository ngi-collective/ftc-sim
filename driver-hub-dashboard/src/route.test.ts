import { describe, expect, it } from 'vitest';
import { followSetup, parseRoute, routePath, type Route } from './route';

describe('routes', () => {
  it('opens each tab directly by path', () => {
    expect(parseRoute('/')).toEqual({ view: 'scene', configName: null });
    expect(parseRoute('/console')).toEqual({ view: 'console', configName: null });
    expect(parseRoute('/camera/')).toEqual({ view: 'camera', configName: null });
    expect(parseRoute('/config')).toEqual({ view: 'config', configName: null });
  });

  it('names a robot config in the path, spaces and all', () => {
    expect(parseRoute('/config/comp%20bot')).toEqual({ view: 'config', configName: 'comp bot' });
    expect(routePath({ view: 'config', configName: 'comp bot' })).toBe('/config/comp%20bot');
  });

  it('round-trips every route it produces', () => {
    for (const route of [
      { view: 'scene', configName: null },
      { view: 'console', configName: null },
      { view: 'config', configName: null },
      { view: 'config', configName: 'example' },
    ] as const) {
      expect(parseRoute(routePath(route))).toEqual(route);
    }
  });

  it('falls back to the default view rather than failing on a stale or broken address', () => {
    expect(parseRoute('/nonsense')).toEqual({ view: 'scene', configName: null });
    expect(parseRoute('/config/%E0%A4%A')).toEqual({ view: 'config', configName: null });
  });
});

describe('startup routing on the robot config', () => {
  const root: Route = { view: 'scene', configName: null };
  const builder: Route = { view: 'config', configName: null };
  const waiting = { name: 'example', problem: 'no robot configuration at /t/robot-config/example.json' };

  it('lands on the builder when the server starts with no robot config', () => {
    expect(followSetup(root, undefined, waiting)).toEqual(builder);
    expect(followSetup({ view: 'console', configName: null }, undefined, waiting)).toEqual(builder);
  });

  it('treats a malformed config the same as a missing one, because the server reports both as setup', () => {
    const malformed = { name: 'example', problem: 'example.json: not JSON' };
    expect(followSetup(root, undefined, malformed)).toEqual(builder);
  });

  it('stays where it is when already on the builder, a named file included', () => {
    expect(followSetup(builder, undefined, waiting)).toBeNull();
    expect(followSetup({ view: 'config', configName: 'x' }, undefined, waiting)).toBeNull();
  });

  it('moves on to the normal start screen once a save ends the wait', () => {
    expect(followSetup(builder, waiting, null)).toEqual(root);
    expect(followSetup({ view: 'config', configName: 'example' }, waiting, null)).toEqual(root);
  });

  it('never moves a page whose server had a robot config from the start', () => {
    for (const route of [root, builder, { view: 'camera', configName: null } as Route]) {
      expect(followSetup(route, undefined, null)).toBeNull();
      expect(followSetup(route, null, null)).toBeNull();
    }
  });

  it('only acts on transitions, so a person may leave the builder while waiting', () => {
    expect(followSetup(root, waiting, waiting)).toBeNull();
    // Nothing has been heard yet (a reconnect has not re-listed): no move either way.
    expect(followSetup(builder, waiting, undefined)).toBeNull();
  });
});
