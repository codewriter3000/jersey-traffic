package com.micharski.jerseytraffic.scene.road;


import java.util.ArrayList;
import java.util.List;


import com.micharski.jerseytraffic.scene.SceneManager;


import javafx.geometry.Point2D;
import javafx.scene.paint.Color;
import javafx.scene.shape.Arc;
import javafx.scene.shape.ArcType;
import javafx.scene.shape.Line;
import javafx.scene.shape.Shape;


public abstract class Road {
    private static final double DOUBLE_SOLID = 1.5;
    private static final double ROAD_WIDTH = 30.0;
    private static final double DEFAULT_ARC_ANGLE_DEGREES = 180.0;
    private static final double MAX_MITER_SCALE = 4.0; // caps offset-point distance on sharp bends


    private List<Point2D> points;
    private List<RoadSegment> segments;
    private List<Shape> travelLines;


    public List<Point2D> getPoints() {
        return points;
    }


    public void setPoints(List<Point2D> points) {
        this.points = points;
    }


    public List<RoadSegment> getSegments() {
        return segments;
    }


    public void setSegments(List<RoadSegment> segments) {
        this.segments = segments;
    }


    public List<Shape> getTravelLines() {
        return travelLines;
    }


    public Road() {
        travelLines = new ArrayList<Shape>();
    }


    public void draw() {
        double shoulderOffset = DOUBLE_SOLID + ROAD_WIDTH;
        double medianOffset = DOUBLE_SOLID;
        double travelOffset = shoulderOffset / 2;


        int segmentCount = points.size() - 1;


        for (int i = 0; i < segmentCount; i++) {
            RoadSegmentGeometry geometry = buildGeometry(i);


            // Shoulder markings
            addToScene(geometry.offsetShape(-shoulderOffset));
            addToScene(geometry.offsetShape(shoulderOffset));


            // Median markings
            addToScene(geometry.offsetShape(-medianOffset));
            addToScene(geometry.offsetShape(medianOffset));


            // Travel lines
            travelLines.add(geometry.offsetShape(travelOffset));
            travelLines.add(geometry.offsetShape(-travelOffset));
        }


        travelLines.forEach(line -> line.setStroke(Color.GREEN));
        SceneManager.getInstance().getRoot().getChildren()
            .addAll(travelLines);
    }


    private void addToScene(Shape shape) {
        SceneManager.getInstance().getRoot().getChildren().add(shape);
    }


    private RoadSegmentGeometry buildGeometry(int index) {
        RoadSegment segment = segments.get(index);
        Point2D p1 = points.get(index);
        Point2D p2 = points.get(index + 1);


        switch (segment.getType()) {
            case STRAIGHT:
                return buildStraightGeometry(index, p1, p2);
            case CURVE:
                return new ArcSegmentGeometry(p1, p2, segment.getArcAngleDegrees());
            default:
                throw new IllegalStateException("Unhandled segment type: " + segment.getType());
        }
    }


    /**
     * Builds a straight segment's offset geometry, mitering its offset
     * vectors with the neighboring segment at each end when that neighbor
     * is also straight. Without this, each segment offsets purely along its
     * own normal, so two straight segments meeting at an angle produce
     * offset lines that land at slightly different points instead of the
     * same point -- the visible gap/overlap at bends.
     */
    private RoadSegmentGeometry buildStraightGeometry(int index, Point2D p1, Point2D p2) {
        Point2D ownNormal = perpendicularNormal(p1, p2);


        Point2D startVector = ownNormal;
        if (index > 0 && segments.get(index - 1).getType() == RoadSegmentType.STRAIGHT) {
            Point2D prevNormal = perpendicularNormal(points.get(index - 1), points.get(index));
            startVector = miterVector(prevNormal, ownNormal);
        }


        Point2D endVector = ownNormal;
        int segmentCount = points.size() - 1;
        if (index < segmentCount - 1 && segments.get(index + 1).getType() == RoadSegmentType.STRAIGHT) {
            Point2D nextNormal = perpendicularNormal(points.get(index + 1), points.get(index + 2));
            endVector = miterVector(ownNormal, nextNormal);
        }


        return new StraightSegmentGeometry(p1, p2, startVector, endVector);
    }


    /**
     * Returns the vector that, when added to a shared vertex and scaled by
     * a signed offset distance, lands exactly on the point where the two
     * adjacent segments' offset lines intersect. This is the bisector of
     * the two normals, scaled by 1/cos(theta/2) where theta is the angle
     * between them -- the standard "miter join" used by vector-graphics
     * stroke rendering. The scale is capped at MAX_MITER_SCALE so a sharp
     * near-reversal doesn't send the offset point flying off to infinity.
     */
    private static Point2D miterVector(Point2D n1, Point2D n2) {
        double sumX = n1.getX() + n2.getX();
        double sumY = n1.getY() + n2.getY();
        double length = Math.hypot(sumX, sumY);


        if (length < 1e-6) {
            // The path folds back on itself ~180 degrees; there's no sane
            // miter direction, so just fall back to this segment's own normal.
            return n1;
        }


        double bisectorX = sumX / length;
        double bisectorY = sumY / length;
        double cosHalfTheta = bisectorX * n1.getX() + bisectorY * n1.getY();


        double scale = cosHalfTheta > 1e-3 ? 1.0 / cosHalfTheta : MAX_MITER_SCALE;
        scale = Math.min(scale, MAX_MITER_SCALE);


        return new Point2D(bisectorX * scale, bisectorY * scale);
    }


    /**
     * Returns the unit vector perpendicular to the segment p1->p2, obtained
     * by rotating the segment's direction vector 90 degrees. This lets
     * shoulder/median/travel offsets track the road's actual angle instead
     * of assuming the road runs flat and horizontal.
     */
    private static Point2D perpendicularNormal(Point2D p1, Point2D p2) {
        double dx = p2.getX() - p1.getX();
        double dy = p2.getY() - p1.getY();
        double length = Math.hypot(dx, dy);


        if (length == 0) {
            // Degenerate segment (identical points): fall back to a
            // vertical offset so callers still get a sane result.
            return new Point2D(0, 1);
        }


        return new Point2D(-dy / length, dx / length);
    }


    /**
     * Moves a point by `distance` along the given (possibly miter-scaled)
     * offset vector.
     */
    private static Point2D offsetPoint(Point2D point, Point2D vector, double distance) {
        return new Point2D(
            point.getX() + vector.getX() * distance,
            point.getY() + vector.getY() * distance);
    }


    /** The kind of geometry connecting two consecutive road points. */
    public enum RoadSegmentType {
        STRAIGHT,
        CURVE
    }


    /**
     * Describes how one road segment (between two consecutive points) should
     * be drawn. Straight segments carry no extra data. Curve segments may
     * optionally specify the arc's included angle in degrees; if omitted,
     * the segment defaults to a 180-degree arc (i.e. the two endpoints sit
     * on the diameter of the circle).
     */
    public static final class RoadSegment {
        private final RoadSegmentType type;
        private final Double arcAngleDegrees;


        public RoadSegment(RoadSegmentType type, Double arcAngleDegrees) {
            if (type == RoadSegmentType.STRAIGHT && arcAngleDegrees != null) {
                throw new IllegalArgumentException("Straight segments do not take an angle");
            }
            if (type == RoadSegmentType.CURVE && arcAngleDegrees != null
                && (arcAngleDegrees <= 0 || arcAngleDegrees > 180)) {
                throw new IllegalArgumentException(
                    "Arc angle must be within (0, 180] degrees, got: " + arcAngleDegrees);
            }


            this.type = type;
            this.arcAngleDegrees = arcAngleDegrees;
        }


        public RoadSegmentType getType() {
            return type;
        }


        /** Only valid for CURVE segments; resolves to the 180-degree default when unspecified. */
        public double getArcAngleDegrees() {
            if (type != RoadSegmentType.CURVE) {
                throw new IllegalStateException("Only CURVE segments have an arc angle");
            }
            return arcAngleDegrees != null ? arcAngleDegrees : DEFAULT_ARC_ANGLE_DEGREES;
        }
    }


    /**
     * Produces a shape offset by a signed perpendicular distance from a
     * road segment's centerline. Implementations hide whether the
     * underlying segment is straight, an arc, or (in the future) some
     * other curve, so the shoulder/median/travel drawing logic in
     * {@link Road#draw()} never needs to know which.
     */
    private interface RoadSegmentGeometry {
        Shape offsetShape(double signedOffset);
    }


    private static final class StraightSegmentGeometry implements RoadSegmentGeometry {
        private final Point2D p1;
        private final Point2D p2;
        private final Point2D startVector;
        private final Point2D endVector;


        StraightSegmentGeometry(Point2D p1, Point2D p2, Point2D startVector, Point2D endVector) {
            this.p1 = p1;
            this.p2 = p2;
            this.startVector = startVector;
            this.endVector = endVector;
        }


        @Override
        public Shape offsetShape(double signedOffset) {
            Point2D a = offsetPoint(p1, startVector, signedOffset);
            Point2D b = offsetPoint(p2, endVector, signedOffset);
            return new Line(a.getX(), a.getY(), b.getX(), b.getY());
        }
    }


    private static final class ArcSegmentGeometry implements RoadSegmentGeometry {
        private final Point2D center;
        private final double radius;
        private final double startAngleDegrees;
        private final double sweepDegrees;


        ArcSegmentGeometry(Point2D p1, Point2D p2, double arcAngleDegrees) {
            double chordLength = p1.distance(p2);
            double halfAngleRad = Math.toRadians(arcAngleDegrees / 2.0);


            this.radius = (chordLength / 2.0) / Math.sin(halfAngleRad);
            double centerOffsetFromMidpoint = radius * Math.cos(halfAngleRad);


            Point2D midpoint = new Point2D(
                (p1.getX() + p2.getX()) / 2.0,
                (p1.getY() + p2.getY()) / 2.0);
            Point2D normal = perpendicularNormal(p1, p2);


            this.center = offsetPoint(midpoint, normal, centerOffsetFromMidpoint);
            this.startAngleDegrees = angleOfPointOnCircle(p1, center);
            this.sweepDegrees = normalizeSweepAngle(angleOfPointOnCircle(p2, center) - startAngleDegrees);
        }


        @Override
        public Shape offsetShape(double signedOffset) {
            Arc arc = new Arc(center.getX(), center.getY(),
                radius + signedOffset, radius + signedOffset,
                startAngleDegrees, sweepDegrees);
            arc.setType(ArcType.OPEN);
            arc.setFill(Color.TRANSPARENT);
            return arc;
        }


        private static double angleOfPointOnCircle(Point2D point, Point2D center) {
            // JavaFX Arc angles increase counter-clockwise in math convention,
            // which appears clockwise on screen because y grows downward.
            return Math.toDegrees(Math.atan2(
                -(point.getY() - center.getY()),
                point.getX() - center.getX()));
        }


        private static double normalizeSweepAngle(double rawDiff) {
            double diff = rawDiff % 360;
            if (diff <= -180) {
                diff += 360;
            }
            if (diff > 180) {
                diff -= 360;
            }
            return diff;
        }
    }


    abstract public void draw(Point2D p1, Point2D p2);
}
