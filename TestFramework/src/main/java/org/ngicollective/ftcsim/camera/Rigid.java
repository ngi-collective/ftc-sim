package org.ngicollective.ftcsim.camera;

/**
 * A rigid transform: where one frame sits in another. {@code a.then(b)} reads "b, which is given in
 * a's frame, expressed in the frame a is given in".
 *
 * <p>{@link Pose3d} describes a pose by its angles, which is what a person measures. Relating
 * several frames to each other needs composition and inverses, which is what this is for.</p>
 */
final class Rigid {

    private final double[][] r;
    private final double[] t;

    private Rigid(double[][] rotation, double[] translation) {
        this.r = rotation;
        this.t = translation;
    }

    /** A frame at a point, from the directions its three axes point. */
    static Rigid ofAxes(Vec3 origin, Vec3 x, Vec3 y, Vec3 z) {
        return new Rigid(new double[][] {
                {x.x(), y.x(), z.x()}, {x.y(), y.y(), z.y()}, {x.z(), y.z(), z.z()}},
                new double[] {origin.x(), origin.y(), origin.z()});
    }

    /** From Limelight's own angle order: {@code Rz(rz) * Ry(ry) * Rx(rx)}, in radians. */
    static Rigid of(double x, double y, double z, double rx, double ry, double rz) {
        double cx = Math.cos(rx);
        double sx = Math.sin(rx);
        double cy = Math.cos(ry);
        double sy = Math.sin(ry);
        double cz = Math.cos(rz);
        double sz = Math.sin(rz);
        return new Rigid(new double[][] {
                {cz * cy, cz * sy * sx - sz * cx, cz * sy * cx + sz * sx},
                {sz * cy, sz * sy * sx + cz * cx, sz * sy * cx - cz * sx},
                {-sy, cy * sx, cy * cx}},
                new double[] {x, y, z});
    }

    /** From the 16 numbers of a row-major 4x4 matrix, as a Limelight field map stores a tag. */
    static Rigid ofRowMajor(double[] m) {
        return new Rigid(new double[][] {
                {m[0], m[1], m[2]}, {m[4], m[5], m[6]}, {m[8], m[9], m[10]}},
                new double[] {m[3], m[7], m[11]});
    }

    Rigid then(Rigid inner) {
        double[][] rotation = new double[3][3];
        double[] translation = new double[3];
        for (int i = 0; i < 3; i++) {
            translation[i] = t[i];
            for (int k = 0; k < 3; k++) {
                translation[i] += r[i][k] * inner.t[k];
                for (int j = 0; j < 3; j++) {
                    rotation[i][j] += r[i][k] * inner.r[k][j];
                }
            }
        }
        return new Rigid(rotation, translation);
    }

    Rigid inverse() {
        double[][] rotation = new double[3][3];
        double[] translation = new double[3];
        for (int i = 0; i < 3; i++) {
            for (int k = 0; k < 3; k++) {
                rotation[i][k] = r[k][i];
                translation[i] -= r[k][i] * t[k];
            }
        }
        return new Rigid(rotation, translation);
    }

    double x() {
        return t[0];
    }

    double y() {
        return t[1];
    }

    double z() {
        return t[2];
    }

    /** Rotation about x in {@link #of}'s order, in degrees. */
    double rxDegrees() {
        return Math.toDegrees(Math.atan2(r[2][1], r[2][2]));
    }

    double ryDegrees() {
        return Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, -r[2][0]))));
    }

    double rzDegrees() {
        return Math.toDegrees(Math.atan2(r[1][0], r[0][0]));
    }

    /** x, y, z, rx, ry, rz: metres and degrees, which is how Limelight writes every pose. */
    double[] toArray() {
        return new double[] {x(), y(), z(), rxDegrees(), ryDegrees(), rzDegrees()};
    }
}
