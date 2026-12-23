/**
 * Which tab the page shows, kept in the address bar so that a tab can be linked to, reloaded, and
 * opened directly.
 *
 * <p>Paths rather than a hash, because the server already answers any extensionless path with the
 * page (see {@code DashboardFront.respond}) and Vite's dev server does the same. So {@code
 * /config} survives a reload in both. The query string is left alone: {@code ?probe} lives there,
 * and switching tabs must not switch the probe off.</p>
 *
 * <p>No router library. There are four tabs and one parameter, and the app has no other
 * navigation, so a dependency would be bigger than the problem.</p>
 */

export const VIEWS = ['scene', 'console', 'camera', 'config'] as const;

export type View = (typeof VIEWS)[number];

export interface Route {
  view: View;
  /** The robot config to open, for {@code /config/<name>}; null everywhere else. */
  configName: string | null;
}

/** The view {@code /} shows, which is what the dashboard opened on before there were routes. */
export const DEFAULT_VIEW: View = 'scene';

/**
 * A path as a route. Anything unrecognised is the default view, never an error: a stale bookmark
 * should still open a dashboard.
 */
export function parseRoute(pathname: string): Route {
  const [first, ...rest] = pathname.split('/').filter((part) => part !== '');
  const view = VIEWS.find((candidate) => candidate === first) ?? DEFAULT_VIEW;
  let configName: string | null = null;
  if (view === 'config' && rest.length > 0) {
    try {
      configName = decodeURIComponent(rest.join('/'));
    } catch {
      // A malformed escape is a typo in the address bar; open the builder without a file.
      configName = null;
    }
  }
  return { view, configName };
}

/** The path for a route; the inverse of {@link parseRoute}. */
export function routePath(route: Route): string {
  if (route.view === 'config' && route.configName) {
    return `/config/${encodeURIComponent(route.configName)}`;
  }
  return route.view === DEFAULT_VIEW ? '/' : `/${route.view}`;
}

/**
 * Where the page should go when the server's robot config wait starts or ends, or null to stay.
 *
 * <p>A server started with no usable robot config (missing, or refused by the loader) has no robot
 * to simulate, and says so with a non-null {@code setup} in {@code config/list}. The page then
 * opens on the builder rather than an empty field. Once a save makes the config usable, the
 * server starts the simulation and {@code setup} turns null, and the page moves on to the normal
 * start screen. With a config already there, {@code setup} is null from the first list and nothing
 * here ever moves the page, so startup is what it was before.</p>
 *
 * <p>Only the transitions move the page, not the state. While waiting, a person may still look at
 * another tab without being dragged back on every list the server sends.</p>
 *
 * @param previous the setup as of the last list, or undefined before the first one
 * @param current the setup the newest list carries, or undefined while there is none yet
 */
export function followSetup(
  route: Route,
  previous: object | null | undefined,
  current: object | null | undefined,
): Route | null {
  const wasWaiting = previous !== null && previous !== undefined;
  const waiting = current !== null && current !== undefined;
  if (waiting && !wasWaiting && route.view !== 'config') {
    return { view: 'config', configName: null };
  }
  if (wasWaiting && current === null && route.view === 'config') {
    return { view: DEFAULT_VIEW, configName: null };
  }
  return null;
}
