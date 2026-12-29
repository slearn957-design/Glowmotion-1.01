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

    // Orbit is a rigid transform about a point. Interpolate the angles rather
    // than the eye position, so a half-turn doesn't cut through the subject.
    static ScenePose camera(float[] key) {
        ScenePose eye=from(key);
        if(key.length<11 || (key[6]==0 && key[7]==0)) return eye;
        ScenePose pivot=from(new float[]{key[8],key[9],key[10],key[6],key[7],0});
        return pivot.child(new ScenePose(eye.origin.minus(pivot.origin),eye.right,eye.down,eye.forward));
    }

    static void travel(float[] key,double right,double down,double forward) {
        Point delta=from(key).rotate(new Point(right,down,forward));
        key[0]+=delta.x;
        key[1]+=delta.y;
        key[2]+=delta.z/PIXELS_PER_Z;
    }

}
