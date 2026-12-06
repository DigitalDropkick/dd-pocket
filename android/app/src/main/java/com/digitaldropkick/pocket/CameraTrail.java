package com.digitaldropkick.pocket;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** One selected signal source, in one camera anchor's local coordinate system. GL thread only. */
final class CameraTrail {
    static final long MS = 1_000_000L;
    static final long MAX_CALLBACK_AGE = 500 * MS, MAX_FRAME_GAP = 200 * MS;
    static final long FRESH = 30_000 * MS, WINDOW = 300_000 * MS;
    static final int MIN_SAMPLES = 5, MAX_SPOTS = 48;
    static final double ADVANTAGE_DB = 6;
    static final float SPOT_RADIUS = .45f, SEPARATION = 1f;

    static final class Position {
        final long at;
        final float x, y, z;

        Position(long at, float x, float y, float z) {
            this.at = at;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        double horizontal(Position other) {
            return Math.hypot(x - other.x, z - other.z);
        }

        Position interpolate(Position next, long when) {
            float t = (float) (when - at) / (next.at - at);
            return new Position(
                    when, x + t * (next.x - x), y + t * (next.y - y), z + t * (next.z - z));
        }
    }

    static final class Spot {
        final int id;
        final Position position;
        private final int[] recent = new int[31];
        int samples, visitSamples;
        long last, previousAt;
        double previousMedian = Double.NaN;

        Spot(int id, Position position) {
            this.id = id;
            this.position = position;
        }

        void revisit() {
            if (visitSamples >= MIN_SAMPLES) {
                previousMedian = median();
                previousAt = last;
            }
            visitSamples = 0;
        }

        void observe(long t, int dbm) {
            recent[visitSamples % recent.length] = dbm;
            visitSamples++;
            samples++;
            last = t;
        }

        double median() {
            int[] values = Arrays.copyOf(recent, Math.min(visitSamples, recent.length));
            if (values.length == 0) return Double.NaN;
            Arrays.sort(values);
            return .5 * (values[(values.length - 1) / 2] + values[values.length / 2]);
        }
    }

    final List<Spot> spots = new ArrayList<>();
    private final ArrayDeque<Position> poses = new ArrayDeque<>();
    private final TreeMap<Long, Integer> pending = new TreeMap<>();
    private final String address;
    private final boolean mesh;
    private Spot current;
    private long consumed, latest;
    private int nextSpot;

    CameraTrail(String address) {
        this(address, false);
    }

    CameraTrail(String address, boolean mesh) {
        this.address = address;
        this.mesh = mesh;
    }

    void clear() {
        poses.clear();
        pending.clear();
        spots.clear();
        current = null;
        consumed = 0;
        latest = 0;
        nextSpot = 0;
    }

    static boolean clockValid(long frame, long elapsed) {
        return frame > 0 && frame <= elapsed && elapsed - frame <= MAX_CALLBACK_AGE;
    }

    static float turnDegrees(float forwardX, float forwardZ, double dx, double dz) {
        if (Math.hypot(forwardX, forwardZ) < .2 || Math.hypot(dx, dz) <= SPOT_RADIUS)
            return Float.NaN;
        return (float)
                Math.toDegrees(
                        Math.atan2(forwardX * dz - forwardZ * dx, forwardX * dx + forwardZ * dz));
    }

    void sample(String addr, long measured, long arrived, int dbm) {
        if (!address.equalsIgnoreCase(addr)
                || !clockValid(measured, arrived)
                || poses.isEmpty()
                || measured < poses.getFirst().at
                || measured <= consumed
                || !RfEvidence.signal(mesh ? RfEvidence.LORA : RfEvidence.BLE, dbm)) return;
        pending.putIfAbsent(measured, dbm);
        if (pending.size() > 128) pending.pollFirstEntry();
        drain();
    }

    void frame(Position p, long now) {
        Position last = poses.peekLast();
        if (!clockValid(p.at, now)
                || !Float.isFinite(p.x)
                || !Float.isFinite(p.y)
                || !Float.isFinite(p.z)) {
            clear();
            return;
        }
        if (last != null && (p.at < last.at || p.at - last.at > MAX_FRAME_GAP)) clear();
        if (last != null && last.at == p.at) return;
        poses.addLast(p);
        while (poses.size() > 2 && p.at - poses.getFirst().at > MAX_CALLBACK_AGE + MAX_FRAME_GAP)
            poses.removeFirst();
        spots.removeIf(s -> p.at - s.last > WINDOW);
        if (!spots.contains(current)) current = null;
        drain();
    }

    private void drain() {
        if (poses.size() < 2) return;
        while (!pending.isEmpty() && pending.firstKey() <= poses.getLast().at) {
            Map.Entry<Long, Integer> sample = pending.pollFirstEntry();
            long when = sample.getKey();
            consumed = when;
            Position previous = null;
            for (Position p : poses) {
                if (p.at == when) {
                    place(p, sample.getValue());
                    break;
                }
                if (p.at > when) {
                    if (previous != null) place(previous.interpolate(p, when), sample.getValue());
                    break;
                }
                previous = p;
            }
        }
    }

    private void place(Position p, int dbm) {
        Spot nearest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (Spot s : spots) {
            double d = p.horizontal(s.position);
            if (d < distance) {
                nearest = s;
                distance = d;
            }
        }
        if (distance >= SEPARATION) {
            if (spots.size() >= MAX_SPOTS) return;
            nearest = new Spot(++nextSpot, p);
            spots.add(nearest);
        } else if (distance > SPOT_RADIUS) return;
        if (nearest != current) {
            nearest.revisit();
            current = nearest;
        }
        nearest.observe(p.at, dbm);
        latest = p.at;
    }

    static final class Guidance {
        final String text;
        final Spot target;

        Guidance(String text, Spot target) {
            this.text = text;
            this.target = target;
        }
    }

    Guidance guidance(long now) {
        if (mesh) {
            String text =
                    spots.isEmpty()
                            ? "Waiting for a timed USB reception"
                            : spots.size() + " sampled phone locations · turn to revisit a marker";
            return new Guidance(text, null);
        }
        if (latest == 0 || now < latest || now - latest > FRESH)
            return new Guidance("Waiting for a fresh advertisement", null);
        Spot best = null;
        double high = Double.NEGATIVE_INFINITY, runner = Double.NEGATIVE_INFINITY;
        for (Spot s : spots) {
            if (s.visitSamples < MIN_SAMPLES || now - s.last > WINDOW) continue;
            double value = s.median();
            if (value > high) {
                runner = high;
                high = value;
                best = s;
            } else runner = Math.max(value, runner);
        }
        if (best == null) return new Guidance("Hold here for five readings", null);
        if (!Double.isFinite(runner)) return new Guidance("Walk to another spot", null);
        if (high - runner < ADVANTAGE_DB) return new Guidance("No clear difference", null);
        if (!Double.isFinite(best.previousMedian)
                || now - best.previousAt > WINDOW
                || best.previousMedian - runner < ADVANTAGE_DB)
            return new Guidance("Revisit spot " + best.id + " to confirm", null);
        return new Guidance("Strongest measured spot " + best.id, best);
    }
}
