# 11. The Limelight is simulated at its HTTP server

Date: 2026-12-27

## Status

Accepted.

## Context

A Limelight 3A finds AprilTags itself and serves the results over HTTP on port 5807. The SDK's
`Limelight3A` polls that server from its own thread and parses the JSON. None of the detection is the
team's code, so there is no reason to draw a picture and run a detector over it, as the webcam does
([ADR-0007](0007-vision-runs-on-the-plain-jvm.md)). What a team can get wrong is everything after:
starting the poll, checking `isValid`, the signs of `tx` and `ty`, and stale results.

## Decision

**Give the OpMode the SDK's real `Limelight3A`, pointed at a small HTTP server on loopback.** The
SDK's threads, timeouts, connection check and parser all run unmodified
([ADR-0001](0001-opmodes-run-unadulterated.md)).

- `FakeLimelight` is the device: a frame rate, a pipeline number and a 25 ms delay between a frame and
  its results. `LimelightVision` works out what is in view from the same scene the webcam draws, so
  scenarios and tipping HIVEs reach both.
- `LimelightServer` holds one port per device name for the life of the JVM, opened when an OpMode
  first asks for the Limelight. The port is fixed by the SDK, so a second simulator on the same
  machine takes 127.0.0.2. macOS does not have that address, and there it fails with an explanation.
- Conventions follow Limelight's sample output where its prose disagrees: `ty` is positive up, target
  z points into the tag, and angles compose as `Rz * Ry * Rx`. `LimelightVisionTest` checks the last
  against the sample itself.
- `botpose` uses only tags in a map sent with `uploadFieldmap`, and is zero without one. BioBuzz's tags
  are on HIVEs that tip, so there is no fixed map to ship.

## Consequences

- The SDK polls in real time while frames come in simulated time. They match in the dashboard. A test
  that steps faster than real time must call `FakeLimelight.awaitPoll` before reading a result.
- Every pipeline is an AprilTag pipeline. Color, neural and Python pipelines, snapshots and calibration
  are not simulated, and those requests fail as a refused request does.
- Each INIT builds a new robot, so the pipeline goes back to 0 and an uploaded field map is forgotten. A
  real Limelight keeps both, so an OpMode that relies on an earlier one having set them fails here.
- Estimated rather than measured: the latencies, the noise, the smallest readable tag (20 px) and the
  steepest angle (75 degrees). Lens distortion and motion blur are not modeled.
- Not known: whether a real Limelight reports `v: 1` for a tag missing from its map (this one does),
  and what `botpose_orb` holds before a heading is sent (zeros here).
