package com.micharski.jerseytraffic.scene.car;


import com.micharski.jerseytraffic.scene.SceneManager;
import com.micharski.jerseytraffic.scene.road.Road;


import javafx.animation.AnimationTimer;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.paint.Color;
import javafx.scene.shape.Arc;
import javafx.scene.shape.Line;
import javafx.scene.shape.Polygon;
import javafx.scene.shape.Shape;
import javafx.scene.transform.Rotate;


import java.util.ArrayList;
import java.util.List;


public class Car {
    private double speed;               // cruising / target speed the car wants to reach
    private double currentSpeed;        // actual instantaneous speed (ramps toward `speed`)
    private double currentHeadingDegrees; // actual facing direction of the car (changes gradually)
    private Point2D frontCenter;
    private Polygon carPolygon;
    private Rotate rotateTransform;


    private static final double DT = 5.0 / 1_000_000_000.0;

    // --- Kinematics tuning ---
    private static final double MAX_ACCELERATION = 30.0;   // px/s^2 while speeding up
    private static final double MAX_DECELERATION = 70.0;   // px/s^2 while braking
    private static final double MAX_TURN_RATE_DEG = 75.0;  // deg/s the car can physically steer
    private static final double STOP_APPROACH_DISTANCE = 60.0; // start braking this far from destination
    private static final double WAYPOINT_ARRIVAL_RADIUS = 10.0;
    private static final double MIN_CORNER_SPEED_FACTOR = 0.25; // never fully stall mid-turn

    // --- Simulated computer vision tuning ---
    private static final double SENSOR_RANGE = 70.0;         // how far the "cameras" can see
    private static final double SENSOR_SIDE_ANGLE = 28.0;     // deg, left/right camera offset from heading
    private static final double LANE_KEEP_GAIN = 1.0;         // steering aggressiveness
    private static final double MAX_VISION_STEER_DEG = 40.0;  // clamp on vision-driven steering per frame
    private static final double SENSOR_SEARCH_RADIUS = SENSOR_RANGE * 1.5;

    // --- Path sampling ---
    private static final double ARC_SAMPLE_STEP_DEGREES = 8.0; // resolution when flattening an Arc into waypoints


    public double getSpeed() {
        return speed;
    }


    public void setSpeed(double speed) {
        this.speed = speed;
    }


    public Point2D getFrontCenter() {
        return this.frontCenter;
    }


    public void setFrontCenter(Point2D frontCenter) {
        this.frontCenter = frontCenter;
        draw();
    }


    public Polygon getCarPolygon() {
        return carPolygon;
    }


    public void setCarPolygon() {
        draw();
    }


    public void setCarPolygon(Polygon carPolygon) {
        this.carPolygon = carPolygon;


        rotateTransform = new Rotate(0, frontCenter.getX(), frontCenter.getY());
        carPolygon.getTransforms().add(rotateTransform);


        SceneManager.getInstance().getRoot().getChildren()
            .add(carPolygon);
    }


    public Car(Point2D frontCenter) {
        this.frontCenter = frontCenter;
    }


    public Car(double x, double y) {
        this.frontCenter = new Point2D(x, y);
        this.speed = 35;
    }


    private void draw() {
        Polygon carPolygon = new Polygon(frontCenter.getX(), frontCenter.getY(),
            frontCenter.getX(), frontCenter.getY() - 7,
            frontCenter.getX() - 5, frontCenter.getY() - 12.5,
            frontCenter.getX() - 50, frontCenter.getY() - 12.5,
            frontCenter.getX() - 51, frontCenter.getY() - 9,
            frontCenter.getX() - 51, frontCenter.getY() + 9,
            frontCenter.getX() - 50, frontCenter.getY() + 12.5,


            // trunk line
            frontCenter.getX() - 35, frontCenter.getY() + 12.5,
            frontCenter.getX() - 35, frontCenter.getY() - 12.5,
            frontCenter.getX() - 35, frontCenter.getY() + 12.5,


            // hood line
            frontCenter.getX() - 15, frontCenter.getY() + 12.5,
            frontCenter.getX() - 15, frontCenter.getY() - 12.5,
            frontCenter.getX() - 15, frontCenter.getY() + 12.5,


            frontCenter.getX() - 5, frontCenter.getY() + 12.5,
            frontCenter.getX(), frontCenter.getY() + 7);


        carPolygon.setFill(Color.TRANSPARENT);
        carPolygon.setStroke(Color.BLACK);


        this.carPolygon = carPolygon;


        rotateTransform = new Rotate(0, frontCenter.getX(), frontCenter.getY());
        carPolygon.getTransforms().add(rotateTransform);


        SceneManager.getInstance().getRoot().getChildren()
            .add(carPolygon);
    }


    public void move() {
        AnimationTimer timer = new AnimationTimer() {
            private long lastTime = -1;


            @Override
            public void handle(long now) {
                if (lastTime < 0) {
                    lastTime = now;
                    return;
                }


                double elapsedSeconds = (now - lastTime) * DT;
                lastTime = now;


                double dx = speed * elapsedSeconds;
                double dy = 0;


                carPolygon.setTranslateX(carPolygon.getTranslateX() + dx);
                carPolygon.setTranslateY(carPolygon.getTranslateY() + dy);


                frontCenter = frontCenter.add(dx, dy);
            }
        };
        timer.start();
    }


    public void moveAlongRoad(Road road) {
        moveAlongRoad(road, false);
    }


    /**
     * Drives the car along the road using a simulated onboard vision system.
     * The road's travel-line waypoints (now including points sampled along
     * any Arc segments) are used only as a coarse destination route, giving
     * the car a general heading and a stopping point. Fine lateral
     * positioning ("staying within the black") is handled by casting
     * virtual camera rays against black-stroked lane boundaries rendered in
     * the scene and steering to stay centered between them. Heading changes
     * are rate-limited and speed ramps via acceleration/deceleration so the
     * car neither snaps to a new angle nor teleports to a new speed.
     */
    public void moveAlongRoad(Road road, boolean reverseDirection) {
        List<Point2D> path = buildTravelPath(road, reverseDirection);


        if (path.size() < 2) {
            throw new IllegalStateException("Road has no usable travel path for this direction");
        }


        currentHeadingDegrees = Math.toDegrees(Math.atan2(
            path.get(1).getY() - path.get(0).getY(),
            path.get(1).getX() - path.get(0).getX()));
        rotateTransform.setPivotX(frontCenter.getX());
        rotateTransform.setPivotY(frontCenter.getY());
        rotateTransform.setAngle(currentHeadingDegrees);
        currentSpeed = 0;


        AnimationTimer timer = new AnimationTimer() {
            private long lastTime = -1;
            private int waypointIndex = 1;


            @Override
            public void handle(long now) {
                if (lastTime < 0) {
                    lastTime = now;
                    return;
                }


                double elapsedSeconds = (now - lastTime) * DT;
                lastTime = now;
                if (elapsedSeconds <= 0) {
                    return;
                }


                if (waypointIndex >= path.size()) {
                    coastToStop(elapsedSeconds);
                    if (currentSpeed <= 0.5) {
                        stop();
                    }
                    return;
                }


                Point2D target = path.get(waypointIndex);
                double distanceToTarget = frontCenter.distance(target);


                while (distanceToTarget < WAYPOINT_ARRIVAL_RADIUS && waypointIndex < path.size() - 1) {
                    waypointIndex++;
                    target = path.get(waypointIndex);
                    distanceToTarget = frontCenter.distance(target);
                }


                boolean onFinalLeg = waypointIndex == path.size() - 1;


                double routeHeading = Math.toDegrees(Math.atan2(
                    target.getY() - frontCenter.getY(),
                    target.getX() - frontCenter.getX()));


                VisionReading vision = takeVisionReading();
                double desiredHeading = normalizeAngle(routeHeading + vision.steeringCorrectionDeg);


                double maxTurnThisFrame = MAX_TURN_RATE_DEG * elapsedSeconds;
                double rawHeadingError = normalizeAngle(desiredHeading - currentHeadingDegrees);
                double appliedHeadingDelta = clamp(rawHeadingError, -maxTurnThisFrame, maxTurnThisFrame);
                currentHeadingDegrees = normalizeAngle(currentHeadingDegrees + appliedHeadingDelta);


                double turnSharpness = Math.min(Math.abs(rawHeadingError) / 45.0, 1.0);
                double corneringSpeedCap = speed * (1.0 - (1.0 - MIN_CORNER_SPEED_FACTOR) * turnSharpness);


                double frontSpeedCap = speed * clamp(vision.frontDistance / SENSOR_RANGE,
                    MIN_CORNER_SPEED_FACTOR, 1.0);


                double targetSpeed = Math.min(corneringSpeedCap, frontSpeedCap);


                if (onFinalLeg && distanceToTarget < STOP_APPROACH_DISTANCE) {
                    double brakingRatio = distanceToTarget / STOP_APPROACH_DISTANCE;
                    targetSpeed = Math.min(targetSpeed, speed * brakingRatio);
                }


                rampSpeedToward(targetSpeed, elapsedSeconds);


                advance(elapsedSeconds);


                if (onFinalLeg && distanceToTarget < WAYPOINT_ARRIVAL_RADIUS && currentSpeed < 1.0) {
                    stop();
                }
            }


            private void coastToStop(double elapsedSeconds) {
                rampSpeedToward(0, elapsedSeconds);
                advance(elapsedSeconds);
            }


            private void advance(double elapsedSeconds) {
                double distanceTraveled = currentSpeed * elapsedSeconds;
                double headingRad = Math.toRadians(currentHeadingDegrees);
                double dx = Math.cos(headingRad) * distanceTraveled;
                double dy = Math.sin(headingRad) * distanceTraveled;


                frontCenter = frontCenter.add(dx, dy);
                carPolygon.setTranslateX(carPolygon.getTranslateX() + dx);
                carPolygon.setTranslateY(carPolygon.getTranslateY() + dy);


                rotateTransform.setPivotX(frontCenter.getX());
                rotateTransform.setPivotY(frontCenter.getY());
                rotateTransform.setAngle(currentHeadingDegrees);
            }
        };


        timer.start();
    }


    private void rampSpeedToward(double targetSpeed, double elapsedSeconds) {
        if (currentSpeed < targetSpeed) {
            currentSpeed = Math.min(targetSpeed, currentSpeed + MAX_ACCELERATION * elapsedSeconds);
        } else if (currentSpeed > targetSpeed) {
            currentSpeed = Math.max(targetSpeed, currentSpeed - MAX_DECELERATION * elapsedSeconds);
        }
    }


    /**
     * Simulates a forward-facing camera array: casts a left, center, and
     * right ray from the car's front and measures distance to the nearest
     * black lane boundary each ray "sees". Returns both the raw distances
     * and a steering correction that nudges the car away from whichever
     * side's boundary is closer, keeping it centered in the black.
     */
    private VisionReading takeVisionReading() {
        List<Line> boundarySegments = collectBlackBoundarySegments();


        double leftDistance = castVisionRay(currentHeadingDegrees - SENSOR_SIDE_ANGLE, boundarySegments);
        double frontDistance = castVisionRay(currentHeadingDegrees, boundarySegments);
        double rightDistance = castVisionRay(currentHeadingDegrees + SENSOR_SIDE_ANGLE, boundarySegments);


        double imbalance = rightDistance - leftDistance; // positive => left boundary closer => steer right
        double correction = LANE_KEEP_GAIN * (imbalance / SENSOR_RANGE) * MAX_VISION_STEER_DEG;
        correction = clamp(correction, -MAX_VISION_STEER_DEG, MAX_VISION_STEER_DEG);


        return new VisionReading(leftDistance, frontDistance, rightDistance, correction);
    }


    private double castVisionRay(double angleDeg, List<Line> boundarySegments) {
        double angleRad = Math.toRadians(angleDeg);
        Point2D direction = new Point2D(Math.cos(angleRad), Math.sin(angleRad));


        double closest = SENSOR_RANGE;
        for (Line segment : boundarySegments) {
            double t = raySegmentIntersectionDistance(frontCenter, direction, segment);
            if (t >= 0 && t < closest) {
                closest = t;
            }
        }
        return closest;
    }


    private double raySegmentIntersectionDistance(Point2D origin, Point2D direction, Line segment) {
        double x1 = segment.getStartX(), y1 = segment.getStartY();
        double x2 = segment.getEndX(), y2 = segment.getEndY();


        double sx = x2 - x1, sy = y2 - y1;
        double rx = direction.getX(), ry = direction.getY();


        double denominator = rx * sy - ry * sx;
        if (Math.abs(denominator) < 1e-9) {
            return -1;
        }


        double t = ((x1 - origin.getX()) * sy - (y1 - origin.getY()) * sx) / denominator;
        double u = ((x1 - origin.getX()) * ry - (y1 - origin.getY()) * rx) / denominator;


        if (t >= 0 && u >= 0 && u <= 1) {
            return t;
        }
        return -1;
    }


    /**
     * Scans the rendered scene for black-stroked shapes near the car and
     * breaks them into line segments. This stands in for a vision pipeline
     * detecting lane markings/curbs from a camera frame, rather than reading
     * the road's internal (green) path data directly.
     */
    private List<Line> collectBlackBoundarySegments() {
        List<Line> segments = new ArrayList<>();


        for (Node node : SceneManager.getInstance().getRoot().getChildren()) {
            if (node == carPolygon || !(node instanceof Shape)) {
                continue;
            }


            Shape shape = (Shape) node;
            if (!(shape.getStroke() instanceof Color)) {
                continue;
            }


            Color stroke = (Color) shape.getStroke();
            if (!isBlack(stroke)) {
                continue;
            }


            if (shape instanceof Line) {
                addSegmentIfNearby(segments, (Line) shape);
            } else if (shape instanceof Polygon) {
                addPolygonEdgesIfNearby(segments, (Polygon) shape);
            } else if (shape instanceof Arc) {
                addArcEdgesIfNearby(segments, (Arc) shape);
            }
        }


        return segments;
    }


    private boolean isBlack(Color color) {
        return color.getRed() < 0.05 && color.getGreen() < 0.05 && color.getBlue() < 0.05
            && color.getOpacity() > 0.01;
    }


    private void addSegmentIfNearby(List<Line> segments, Line line) {
        Point2D start = new Point2D(line.getStartX(), line.getStartY());
        Point2D end = new Point2D(line.getEndX(), line.getEndY());


        if (frontCenter.distance(start) <= SENSOR_SEARCH_RADIUS
            || frontCenter.distance(end) <= SENSOR_SEARCH_RADIUS) {
            segments.add(line);
        }
    }


    private void addPolygonEdgesIfNearby(List<Line> segments, Polygon polygon) {
        List<Double> points = polygon.getPoints();
        int vertexCount = points.size() / 2;


        for (int i = 0; i < vertexCount; i++) {
            double x1 = points.get(2 * i);
            double y1 = points.get(2 * i + 1);
            int next = (i + 1) % vertexCount;
            double x2 = points.get(2 * next);
            double y2 = points.get(2 * next + 1);


            Point2D p1 = new Point2D(x1, y1);
            Point2D p2 = new Point2D(x2, y2);


            if (frontCenter.distance(p1) <= SENSOR_SEARCH_RADIUS
                || frontCenter.distance(p2) <= SENSOR_SEARCH_RADIUS) {
                segments.add(new Line(x1, y1, x2, y2));
            }
        }
    }


    /**
     * Flattens a black-stroked Arc into short line segments the same way
     * {@link #sampleArcPoints(Arc)} does for path building, so the vision
     * system can "see" curved lane boundaries too.
     */
    private void addArcEdgesIfNearby(List<Line> segments, Arc arc) {
        List<Point2D> arcPoints = sampleArcPoints(arc);


        for (int i = 0; i < arcPoints.size() - 1; i++) {
            Point2D p1 = arcPoints.get(i);
            Point2D p2 = arcPoints.get(i + 1);


            if (frontCenter.distance(p1) <= SENSOR_SEARCH_RADIUS
                || frontCenter.distance(p2) <= SENSOR_SEARCH_RADIUS) {
                segments.add(new Line(p1.getX(), p1.getY(), p2.getX(), p2.getY()));
            }
        }
    }


    private static double normalizeAngle(double angleDeg) {
        double a = angleDeg % 360;
        if (a > 180) {
            a -= 360;
        }
        if (a < -180) {
            a += 360;
        }
        return a;
    }


    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }


    private List<Point2D> buildTravelPath(Road road, boolean reverseDirection) {
        List<Shape> travelLines = road.getTravelLines();
        List<Point2D> path = new ArrayList<>();


        int startIndex = reverseDirection ? 1 : 0;


        for (int i = startIndex; i < travelLines.size(); i += 2) {
            Shape shape = travelLines.get(i);
            List<Point2D> segmentPoints = extractShapePoints(shape);


            if (path.isEmpty()) {
                path.add(segmentPoints.get(0));
            }
            for (int j = 1; j < segmentPoints.size(); j++) {
                path.add(segmentPoints.get(j));
            }
        }


        return path;
    }


    /**
     * Returns the ordered points describing a travel-line shape: exactly
     * two for a straight Line, or a dense set of points sampled along the
     * sweep for an Arc so curved segments produce a smooth curved route
     * rather than a single straight-line shortcut across the chord.
     */
    private List<Point2D> extractShapePoints(Shape shape) {
        if (shape instanceof Line) {
            Line line = (Line) shape;
            List<Point2D> points = new ArrayList<>();
            points.add(new Point2D(line.getStartX(), line.getStartY()));
            points.add(new Point2D(line.getEndX(), line.getEndY()));
            return points;
        } else if (shape instanceof Arc) {
            return sampleArcPoints((Arc) shape);
        }


        throw new IllegalStateException("Unsupported travel line shape: " + shape.getClass());
    }


    private List<Point2D> sampleArcPoints(Arc arc) {
        double startAngle = arc.getStartAngle();
        double sweep = arc.getLength();
        int steps = Math.max(1, (int) Math.ceil(Math.abs(sweep) / ARC_SAMPLE_STEP_DEGREES));


        List<Point2D> points = new ArrayList<>();
        for (int s = 0; s <= steps; s++) {
            double angleDeg = startAngle + sweep * s / (double) steps;
            double angleRad = Math.toRadians(angleDeg);


            double x = arc.getCenterX() + arc.getRadiusX() * Math.cos(angleRad);
            double y = arc.getCenterY() - arc.getRadiusY() * Math.sin(angleRad);
            points.add(new Point2D(x, y));
        }
        return points;
    }


    /** Result of a single simulated camera sweep. */
    private static final class VisionReading {
        final double leftDistance;
        final double frontDistance;
        final double rightDistance;
        final double steeringCorrectionDeg;


        VisionReading(double leftDistance, double frontDistance, double rightDistance,
                      double steeringCorrectionDeg) {
            this.leftDistance = leftDistance;
            this.frontDistance = frontDistance;
            this.rightDistance = rightDistance;
            this.steeringCorrectionDeg = steeringCorrectionDeg;
        }
    }
}