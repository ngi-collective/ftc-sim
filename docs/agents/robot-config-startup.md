# Startup without a robot config

`DashboardMain` asks `org.ngicollective.ftcsim.sim.RobotConfigStore.standard(name).check()` before
it builds anything (`name` is `--robot-config`, default `example`, the file `ExampleRobot` reads).
Present means the file exists **and** `RobotConfig.load` accepts it; missing and malformed are both
absent.

- **Present:** startup is unchanged. `config/list` carries `"setup": null`, and the page never moves.
- **Absent:** the session starts with `SetupDashboardBackend` (no robot, no OpModes, no scene) and
  `config/list` carries `"setup": {name, problem}`. The page goes to `/config` (replaceState), offers
  a new robot under `name`, and shows `problem`. Saving that name through the builder makes
  `DashboardProtocol` build the real session, carry over alliance and sim speed, and broadcast
  `config/list` (setup null) and then the full greeting. The page moves on to `/` without a reload.
  A save under another name leaves the session waiting.

Automated: `DashboardSetupTest` (Java), `App.startup.test.tsx`, `route.test.ts` (`followSetup`),
`ConfigBuilder.test.tsx`, `messages.test.ts`.

## Manual check

1. Move `TeamCode/robot-config/example.json` aside, or break it (`echo '{}' > ...example.json`).
2. `mise run dashboard`. The log says `no robot to simulate yet: ...` and
   `the page opens on the config builder; save "example" there`.
3. Open the dashboard (localhost, port 8765). Expect `/config`, a yellow "No robot to simulate yet"
   bar, and file name `example`. INIT and other robot actions are refused with a message pointing
   to the builder.
4. Press **save**. Expect the URL to become `/`, the 3D field with the robot, and an OpMode list.
   Every other open tab follows.
5. Restore the file (`git checkout TeamCode/robot-config/example.json`), restart, and open `/`.
   Expect the field directly, as before. `/config/example` still opens the builder directly.

Note: the UI build (`:buildDashboardUi`) typechecks tests that import `example.json`, so build the
UI before moving the file aside.
