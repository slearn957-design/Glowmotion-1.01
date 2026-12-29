package com.example.astra;

import java.util.ArrayList;
import java.util.List;

/** Camera-space plane basis and projective map, shared across output sizes. */
final class PlaneProjection {
    final ScenePose.Point center;
    final ScenePose.Point right;
    final ScenePose.Point down;
    final double focal;
    final boolean back;
    final boolean edgeOn;

    PlaneProjection(ScenePose plane, ScenePose camera) {
        this(plane,camera,1);
    }

    PlaneProjection(ScenePose plane, ScenePose camera,double zoom) {
        focal=ScenePose.FOCAL_LENGTH*zoom;
        center = camera.local(plane.origin);
        ScenePose.Point towardsCamera = camera.origin.minus(plane.origin);
        double facing = plane.forward.dot(towardsCamera);
        edgeOn = Math.abs(facing) < 0.000001;
        back = facing > 0;
        ScenePose.Point axis = back
            ? new ScenePose.Point(-plane.right.x, -plane.right.y, -plane.right.z)
            : plane.right;
        right = new ScenePose.Point(axis.dot(camera.right), axis.dot(camera.down), axis.dot(camera.forward));
        down = new ScenePose.Point(plane.down.dot(camera.right), plane.down.dot(camera.down), plane.down.dot(camera.forward));
    }

    float roll() {
        return (float) Math.toDegrees(Math.atan2(right.y, right.x));
    }

    private double depth(double x, double y) {
        return center.z + right.z * x + down.z * y;
    }

    /** Maps local layer pixels to offsets from the viewport center, preserving perspective. */
    float[] matrix(double focal, double outputScaleX, double outputScaleY) {
        double fx = focal * outputScaleX;
        double fy = focal * outputScaleY;
        return new float[] {
            (float)(fx * right.x), (float)(fx * down.x), (float)(fx * center.x),
            (float)(fy * right.y), (float)(fy * down.y), (float)(fy * center.y),
            (float)right.z, (float)down.z, (float)center.z
        };
    }

    /** Source-local polygon for clipping before the projective transform. */
    List<double[]> visibleSource(double halfWidth, double halfHeight) {
        if (edgeOn || halfWidth <= 0 || halfHeight <= 0) return List.of();
        double[][] corners = {
            {-halfWidth, -halfHeight}, {halfWidth, -halfHeight},
            {halfWidth, halfHeight}, {-halfWidth, halfHeight}
        };
        List<double[]> clipped = new ArrayList<>(5);
        double[] prev = corners[3];
        double prevDepth = depth(prev[0], prev[1]);
        for (double[] next : corners) {
            double nextDepth = depth(next[0], next[1]);
            boolean prevIn = prevDepth >= ScenePose.NEAR;
            boolean nextIn = nextDepth >= ScenePose.NEAR;
            if (prevIn != nextIn) {
                double t = (ScenePose.NEAR - prevDepth) / (nextDepth - prevDepth);
                clipped.add(new double[] {
                    prev[0] + (next[0] - prev[0]) * t,
                    prev[1] + (next[1] - prev[1]) * t
                });
            }
            if (nextIn) clipped.add(next);
            prev = next;
            prevDepth = nextDepth;
        }
        return clipped;
    }
}
