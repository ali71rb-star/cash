package com.abrothers.cashreader;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** Recognises a note by its picture: corner features, rotation-aware descriptors and a geometry check. */
public final class NoteMatcher {
    public static final class Result {
        public final int amount, inliers;
        public final float likeness;
        public final boolean strong;
        public final String side;
        private Template from;
        private double[] model;
        Result(int amount, String side, int inliers, float likeness, boolean strong) {
            this.amount = amount; this.side = side; this.inliers = inliers; this.likeness = likeness; this.strong = strong;
        }
        /** True when the match came from a shipped picture, so it is safe to learn from. */
        public boolean teachable() { return !from.learned; }
        public int width() { return from.img.w; }
        public int height() { return from.img.h; }
    }

    /** The best candidate of the last picture, accepted or not, for the error log. */
    public volatile String closest = "nothing";

    /** Cuts the note out of the camera picture and lays it flat; null if part of it is out of view. */
    public byte[] flatten(byte[] gray, int w, int h, Result r) {
        int tw = r.from.img.w, th = r.from.img.h, outside = 0;
        double[] m = r.model;
        byte[] out = new byte[tw * th];
        for (int y = 0; y < th; y++) {
            for (int x = 0; x < tw; x++) {
                int u = (int) Math.round(m[0] * x + m[1] * y + m[2]), v = (int) Math.round(m[3] * x + m[4] * y + m[5]);
                if (u < 0 || v < 0 || u >= w || v >= h) { outside++; out[y * tw + x] = (byte) 128; }
                else out[y * tw + x] = gray[v * w + u];
            }
        }
        return outside > tw * th / 20 ? null : out;
    }

    private static final class Img {
        final byte[] p; final int w, h;
        Img(byte[] p, int w, int h) { this.p = p; this.w = w; this.h = h; }
        int at(int x, int y) { return p[y * w + x] & 255; }
    }

    private static final class Feature {
        float x, y; int score; final long[] d = new long[4];
    }

    private static final class Template {
        int amount; String side; Img img; List<Feature> features; boolean learned;
    }

    private static final int[][] CIRCLE = {{0,-3},{1,-3},{2,-2},{3,-1},{3,0},{3,1},{2,2},{1,3},{0,3},{-1,3},{-2,2},{-3,1},{-3,0},{-3,-1},{-2,-2},{-1,-3}};
    private static final int BORDER = 16;
    private static final int[][] PATTERN = new int[256][4];
    static {
        Random r = new Random(7);
        for (int[] q : PATTERN) {
            for (int i = 0; i < 4; i++) q[i] = (int) Math.max(-10, Math.min(10, Math.round(r.nextGaussian() * 5.0)));
        }
    }

    private final List<Template> templates = new ArrayList<>();

    public void add(int amount, String side, byte[] gray, int w, int h) {
        add(amount, side, gray, w, h, false);
    }

    public void add(int amount, String side, byte[] gray, int w, int h, boolean learned) {
        Template t = new Template();
        t.learned = learned;
        t.amount = amount; t.side = side; t.img = new Img(gray, w, h);
        t.features = features(t.img, 4, 450);
        // The same side seen leaning away to the left, right, top and bottom.
        double[][] leans = {{0.82, 0, 1}, {0.82, 1, 1}, {0.75, 0, 0}, {0.75, 1, 0}};
        for (double[] lean : learned ? new double[0][] : leans) {
            float[] map = new float[2];
            boolean vertical = lean[2] == 0;
            Img warped = lean(t.img, lean[0], lean[1] == 1, vertical);
            List<Feature> extra = features(warped, 2, 160);
            for (Feature f : extra) {
                unlean(f.x, f.y, w, h, lean[0], lean[1] == 1, vertical, map);
                f.x = map[0]; f.y = map[1];
                t.features.add(f);
            }
        }
        templates.add(t);
    }

    public int size() { return templates.size(); }

    private static double shrink(double pos, double amount, boolean far) {
        return far ? 1 - (1 - amount) * pos : amount + (1 - amount) * pos;
    }

    private static Img lean(Img s, double amount, boolean far, boolean vertical) {
        byte[] out = new byte[s.w * s.h];
        Arrays.fill(out, (byte) 128);
        for (int y = 0; y < s.h; y++) {
            for (int x = 0; x < s.w; x++) {
                double sx = x, sy = y;
                if (vertical) {
                    double k = shrink(y / (double) s.h, amount, far);
                    sx = (x - s.w / 2.0) / k + s.w / 2.0;
                } else {
                    double k = shrink(x / (double) s.w, amount, far);
                    sy = (y - s.h / 2.0) / k + s.h / 2.0;
                }
                if (sx >= 0 && sy >= 0 && sx < s.w && sy < s.h) out[y * s.w + x] = s.p[(int) sy * s.w + (int) sx];
            }
        }
        return new Img(out, s.w, s.h);
    }

    private static void unlean(float x, float y, int w, int h, double amount, boolean far, boolean vertical, float[] out) {
        out[0] = x; out[1] = y;
        if (vertical) out[0] = (float) ((x - w / 2.0) / shrink(y / (double) h, amount, far) + w / 2.0);
        else out[1] = (float) ((y - h / 2.0) / shrink(x / (double) w, amount, far) + h / 2.0);
    }

    private static Img resize(Img s, double scale) {
        int w = (int) Math.round(s.w * scale), h = (int) Math.round(s.h * scale);
        byte[] out = new byte[w * h];
        for (int y = 0; y < h; y++) {
            double fy = Math.min(s.h - 1.001, y / scale);
            int y0 = (int) fy; double ay = fy - y0;
            for (int x = 0; x < w; x++) {
                double fx = Math.min(s.w - 1.001, x / scale);
                int x0 = (int) fx; double ax = fx - x0;
                double top = s.at(x0, y0) * (1 - ax) + s.at(x0 + 1, y0) * ax;
                double bot = s.at(x0, y0 + 1) * (1 - ax) + s.at(x0 + 1, y0 + 1) * ax;
                out[y * w + x] = (byte) (top * (1 - ay) + bot * ay);
            }
        }
        return new Img(out, w, h);
    }

    private static Img blur(Img s) {
        int w = s.w, h = s.h;
        int[] sum = new int[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            int row = 0;
            for (int x = 0; x < w; x++) {
                row += s.at(x, y);
                sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row;
            }
        }
        byte[] out = new byte[w * h];
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - 2), y1 = Math.min(h, y + 3);
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - 2), x1 = Math.min(w, x + 3);
                int v = sum[y1 * (w + 1) + x1] - sum[y0 * (w + 1) + x1] - sum[y1 * (w + 1) + x0] + sum[y0 * (w + 1) + x0];
                out[y * w + x] = (byte) (v / ((x1 - x0) * (y1 - y0)));
            }
        }
        return new Img(out, w, h);
    }

    private static int cornerScore(Img im, int x, int y, int t) {
        int c = im.at(x, y), hi = c + t, lo = c - t;
        int bright = 0, dark = 0, run = 0, runDark = 0, best = 0, bestDark = 0, sum = 0;
        for (int i = 0; i < 25; i++) {
            int v = im.at(x + CIRCLE[i & 15][0], y + CIRCLE[i & 15][1]);
            if (v > hi) { run++; if (run > best) best = run; } else run = 0;
            if (v < lo) { runDark++; if (runDark > bestDark) bestDark = runDark; } else runDark = 0;
            if (i < 16) sum += Math.abs(v - c);
        }
        return best >= 9 || bestDark >= 9 ? sum : 0;
    }

    private static List<Feature> features(Img base, int levels, int max) {
        List<Feature> all = new ArrayList<>();
        double scale = 1;
        double share = 0, part = 1;
        for (int l = 0; l < levels; l++) { share += part; part /= 1.6; }
        part = 1;
        for (int l = 0; l < levels; l++, scale /= 1.3, part /= 1.6) {
            Img im = l == 0 ? base : resize(base, scale);
            if (im.w <= BORDER * 3 || im.h <= BORDER * 3) break;
            Img smooth = blur(im);
            int[] score = new int[im.w * im.h];
            for (int y = BORDER; y < im.h - BORDER; y++)
                for (int x = BORDER; x < im.w - BORDER; x++) score[y * im.w + x] = cornerScore(im, x, y, 12);
            // Keep the best corners of every cell so the whole picture is covered.
            int cell = 32, perLevel = (int) (max * part / share);
            int cells = Math.max(1, ((im.w + cell - 1) / cell) * ((im.h + cell - 1) / cell));
            int perCell = Math.max(2, perLevel * 2 / cells);
            List<int[]> picked = new ArrayList<>();
            for (int cy = 0; cy < im.h; cy += cell) {
                for (int cx = 0; cx < im.w; cx += cell) {
                    List<int[]> here = new ArrayList<>();
                    for (int y = Math.max(cy, BORDER); y < Math.min(cy + cell, im.h - BORDER); y++) {
                        for (int x = Math.max(cx, BORDER); x < Math.min(cx + cell, im.w - BORDER); x++) {
                            int s = score[y * im.w + x];
                            if (s == 0) continue;
                            if (s < score[y * im.w + x - 1] || s <= score[y * im.w + x + 1]
                                    || s < score[(y - 1) * im.w + x] || s <= score[(y + 1) * im.w + x]) continue;
                            here.add(new int[]{x, y, s});
                        }
                    }
                    here.sort((a, b) -> b[2] - a[2]);
                    for (int i = 0; i < Math.min(perCell, here.size()); i++) picked.add(here.get(i));
                }
            }
            picked.sort((a, b) -> b[2] - a[2]);
            for (int i = 0; i < Math.min(perLevel, picked.size()); i++) {
                int x = picked.get(i)[0], y = picked.get(i)[1];
                Feature f = new Feature();
                f.x = (float) (x / scale); f.y = (float) (y / scale); f.score = picked.get(i)[2];
                describe(smooth, x, y, f.d);
                all.add(f);
            }
        }
        return all;
    }

    private static void describe(Img im, int x, int y, long[] d) {
        long mx = 0, my = 0;
        for (int v = -12; v <= 12; v++)
            for (int u = -12; u <= 12; u++) {
                if (u * u + v * v > 144) continue;
                int p = im.at(x + u, y + v);
                mx += (long) u * p; my += (long) v * p;
            }
        double a = Math.atan2(my, mx), c = Math.cos(a), s = Math.sin(a);
        for (int i = 0; i < 256; i++) {
            int[] q = PATTERN[i];
            int p1 = im.at(x + (int) Math.round(c * q[0] - s * q[1]), y + (int) Math.round(s * q[0] + c * q[1]));
            int p2 = im.at(x + (int) Math.round(c * q[2] - s * q[3]), y + (int) Math.round(s * q[2] + c * q[3]));
            if (p1 < p2) d[i >> 6] |= 1L << (i & 63);
        }
    }

    /** gray is the camera picture, any orientation. Returns null unless one amount clearly fits. */
    public Result match(byte[] gray, int w, int h) {
        Img frame = new Img(gray, w, h);
        Result found = matchAt(frame, 5, 800);
        if (found != null) return found;
        // A note held close overfills the picture: look again at a much smaller copy, where its
        // large shapes are the size of the stored pictures.
        String first = closest;
        found = matchAt(resize(frame, 0.42), 3, 600);
        if (found == null) { closest = first + " / small: " + closest; return null; }
        for (int i = 0; i < 6; i++) found.model[i] /= 0.42;
        return found;
    }

    private Result matchAt(Img frame, int levels, int corners) {
        List<Feature> seen = features(frame, levels, corners);
        if (seen.size() < 30) return null;
        Result best = null;
        int rival = 0;
        // One processor core per picture template, so a match stays quick on a phone.
        List<Result> scored = templates.parallelStream().map(t -> score(t, seen, frame))
                .collect(java.util.stream.Collectors.toList());
        for (Result r : scored) {
            if (r == null) continue;
            if (best == null || r.inliers * r.likeness > best.inliers * best.likeness) {
                if (best != null && best.amount != r.amount) rival = Math.max(rival, best.inliers);
                best = r;
            } else if (best.amount != r.amount) rival = Math.max(rival, r.inliers);
        }
        closest = best == null ? "nothing (corners=" + seen.size() + ")"
                : best.amount + best.side + " points=" + best.inliers + " likeness=" + Math.round(best.likeness * 100) / 100f + " rival=" + rival;
        if (best == null) return null;
        if (best.inliers < 12 || best.likeness < 0.30f || best.inliers < rival * 1.3f) return null;
        boolean strong = best.inliers >= 22 && best.likeness >= 0.42f && best.inliers >= rival * 1.8f;
        Result out = new Result(best.amount, best.side, best.inliers, best.likeness, strong);
        out.from = best.from; out.model = best.model;
        return out;
    }

    private Result score(Template t, List<Feature> seen, Img frame) {
        List<float[]> pairs = new ArrayList<>();
        for (Feature f : seen) {
            int d1 = 999, d2 = 999;
            Feature nearest = null;
            for (Feature g : t.features) {
                int d = Long.bitCount(f.d[0] ^ g.d[0]) + Long.bitCount(f.d[1] ^ g.d[1])
                        + Long.bitCount(f.d[2] ^ g.d[2]) + Long.bitCount(f.d[3] ^ g.d[3]);
                if (d < d1) {
                    // The same spot from another view is not a competing answer.
                    if (nearest == null || Math.abs(nearest.x - g.x) + Math.abs(nearest.y - g.y) > 6) d2 = d1;
                    d1 = d; nearest = g;
                } else if (d < d2 && Math.abs(nearest.x - g.x) + Math.abs(nearest.y - g.y) > 6) d2 = d;
            }
            if (nearest != null && d1 <= 72 && d1 < d2 * 0.90f) pairs.add(new float[]{nearest.x, nearest.y, f.x, f.y});
        }
        if (pairs.size() < 10) return null;
        double[] model = ransac(pairs);
        if (model == null) return null;
        List<float[]> good = inliers(pairs, model, 7);
        for (int i = 0; i < 2; i++) {
            double[] refined = affine(good);
            if (refined == null) break;
            List<float[]> again = inliers(pairs, refined, 6);
            if (again.size() < good.size()) break;
            good = again; model = refined;
        }
        if (good.size() < 10) return null;
        // One template point counts once, however many camera points landed on it.
        List<float[]> unique = new ArrayList<>();
        for (float[] p : good) {
            boolean dup = false;
            for (float[] q : unique) if (Math.abs(p[0] - q[0]) + Math.abs(p[1] - q[1]) < 5) { dup = true; break; }
            if (!dup) unique.add(p);
        }
        double det = model[0] * model[4] - model[1] * model[3];
        if (det < 0.12 || det > 9) return null;
        Result found = new Result(t.amount, t.side, unique.size(), likeness(t, frame, model), false);
        found.from = t; found.model = model;
        return found;
    }

    private static double[] ransac(List<float[]> pairs) {
        Random r = new Random(1);
        double[] best = null;
        int bestCount = 0;
        for (int it = 0; it < 700; it++) {
            float[] a = pairs.get(r.nextInt(pairs.size())), b = pairs.get(r.nextInt(pairs.size()));
            double dx = b[0] - a[0], dy = b[1] - a[1], len = dx * dx + dy * dy;
            if (len < 900) continue;
            double ex = b[2] - a[2], ey = b[3] - a[3];
            double c = (dx * ex + dy * ey) / len, s = (dx * ey - dy * ex) / len;
            double scale = c * c + s * s;
            if (scale < 0.16 || scale > 8) continue;
            double[] m = {c, -s, a[2] - c * a[0] + s * a[1], s, c, a[3] - s * a[0] - c * a[1]};
            int n = 0;
            for (float[] p : pairs) if (error(p, m) < 100) n++;
            if (n > bestCount) { bestCount = n; best = m; }
        }
        return bestCount >= 7 ? best : null;
    }

    private static double error(float[] p, double[] m) {
        double x = m[0] * p[0] + m[1] * p[1] + m[2] - p[2], y = m[3] * p[0] + m[4] * p[1] + m[5] - p[3];
        return x * x + y * y;
    }

    private static List<float[]> inliers(List<float[]> pairs, double[] m, double tol) {
        List<float[]> out = new ArrayList<>();
        for (float[] p : pairs) if (error(p, m) < tol * tol) out.add(p);
        return out;
    }

    private static double[] affine(List<float[]> pts) {
        if (pts.size() < 6) return null;
        double mx = 0, my = 0, mu = 0, mv = 0;
        for (float[] p : pts) { mx += p[0]; my += p[1]; mu += p[2]; mv += p[3]; }
        int n = pts.size();
        mx /= n; my /= n; mu /= n; mv /= n;
        double xx = 0, xy = 0, yy = 0, xu = 0, yu = 0, xv = 0, yv = 0;
        for (float[] p : pts) {
            double x = p[0] - mx, y = p[1] - my, u = p[2] - mu, v = p[3] - mv;
            xx += x * x; xy += x * y; yy += y * y; xu += x * u; yu += y * u; xv += x * v; yv += y * v;
        }
        double det = xx * yy - xy * xy;
        if (Math.abs(det) < 1e-6) return null;
        double a = (xu * yy - yu * xy) / det, b = (yu * xx - xu * xy) / det;
        double c = (xv * yy - yv * xy) / det, d = (yv * xx - xv * xy) / det;
        return new double[]{a, b, mu - a * mx - b * my, c, d, mv - c * mx - d * my};
    }

    /** Lays the template over the camera picture and compares them block by block. */
    private static float likeness(Template t, Img frame, double[] m) {
        Img s = t.img;
        int cols = 8, rows = 4, n = 8;
        double total = 0;
        int blocks = 0;
        for (int by = 0; by < rows; by++) {
            for (int bx = 0; bx < cols; bx++) {
                // The portrait and heading look alike on every front, so they say nothing about the amount.
                if (t.side.equals("f") && bx >= 2 && bx <= 5) continue;
                double sa = 0, sb = 0, saa = 0, sbb = 0, sab = 0;
                int count = 0;
                for (int j = 0; j < n; j++) {
                    for (int i = 0; i < n; i++) {
                        double x = (bx + (i + 0.5) / n) * s.w / cols, y = (by + (j + 0.5) / n) * s.h / rows;
                        int u = (int) Math.round(m[0] * x + m[1] * y + m[2]), v = (int) Math.round(m[3] * x + m[4] * y + m[5]);
                        if (u < 1 || v < 1 || u >= frame.w - 1 || v >= frame.h - 1) continue;
                        double a = area(s, (int) x, (int) y), b = area(frame, u, v);
                        sa += a; sb += b; saa += a * a; sbb += b * b; sab += a * b; count++;
                    }
                }
                if (count < n * n / 2) continue;
                double va = saa - sa * sa / count, vb = sbb - sb * sb / count;
                if (va / count < 30) continue;
                total += vb > 1 ? (sab - sa * sb / count) / Math.sqrt(va * vb) : 0;
                blocks++;
            }
        }
        return blocks < 5 ? 0 : (float) (total / blocks);
    }

    private static double area(Img s, int x, int y) {
        x = Math.max(1, Math.min(s.w - 2, x)); y = Math.max(1, Math.min(s.h - 2, y));
        return (s.at(x, y) * 4 + s.at(x - 1, y) + s.at(x + 1, y) + s.at(x, y - 1) + s.at(x, y + 1)) / 8.0;
    }
}
