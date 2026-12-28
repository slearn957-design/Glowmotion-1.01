package com.example.astra;

/** Rigid transforms in canvas pixels, with a right-handed Z-forward camera. */
final class ScenePose {
    static final double FOCAL_LENGTH = 1000;
    static final double PIXELS_PER_Z = 200;
    static final double NEAR = 1;

    static final class Point {
        final double x, y, z;

        Point(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        Point plus(Point b) {
            return new Point(x + b.x, y + b.y, z + b.z);
        }

        Point minus(Point b) {
            return new Point(x - b.x, y - b.y, z - b.z);
        }

        double dot(Point b) {
            return x * b.x + y * b.y + z * b.z;
        }
    }

    final Point origin;
    final Point right;
    final Point down;
    final Point forward;

    ScenePose(Point origin, Point right, Point down, Point forward) {
        this.origin = origin;
        this.right = right;
        this.down = down;
        this.forward = forward;
    }

    static ScenePose from(float[] key) {
        double pitch = Math.toRadians(key[3]);
        double yaw = Math.toRadians(key[4]);
        double roll = Math.toRadians(key[5]);
        double c = Math.cos(pitch), s = Math.sin(pitch);
        double a = Math.cos(yaw), b = Math.sin(yaw);
        double u = Math.cos(roll), v = Math.sin(roll);
        return new ScenePose(
            new Point(key[0], key[1], key[2] * PIXELS_PER_Z),
            new Point(a*u - b*s*v, c*v, -b*u - a*s*v),
            new Point(-a*v - b*s*u, c*u, b*v - a*s*u),
            new Point(b*c, s, a*c)
        );
    }

    Point rotate(Point p) {
        return new Point(
            right.x * p.x + down.x * p.y + forward.x * p.z,
            right.y * p.x + down.y * p.y + forward.y * p.z,
            right.z * p.x + down.z * p.y + forward.z * p.z
        );
    }

    Point world(Point p) {
        return origin.plus(rotate(p));
    }

    Point local(Point p) {
        Point d = p.minus(origin);
        return new Point(d.dot(right), d.dot(down), d.dot(forward));
    }

    ScenePose child(ScenePose p) {
        return new ScenePose(world(p.origin), rotate(p.right), rotate(p.down), rotate(p.forward));
    }

    /** Screen-space relative roll for the existing 2D transform adapter. */
    float rollRelativeTo(ScenePose camera) {
        double x = right.dot(camera.right);
        double y = right.dot(camera.down);
        if (forward.dot(camera.forward) < 0) {
            x = -x;
            y = -y;
        }
        return (float) Math.toDegrees(Math.atan2(y, x));
    }
}
