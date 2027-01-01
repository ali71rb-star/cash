package com.abrothers.cashreader;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads the Urdu side of a note without an Urdu OCR. The serial number, which the text reader does
 * find, sits at a known place on every note. From its position, size and slant the whole note is laid
 * over each stored front picture, and the Urdu words, numerals and patterns are compared.
 */
public final class SerialAnchor {
    public static final class Result {
        public final int amount;
        public final float likeness, lead;
        Result(int amount, float likeness, float lead) { this.amount = amount; this.likeness = likeness; this.lead = lead; }
    }

    // Serial number boxes on the 480 pixel wide front pictures: x0, y0, x1, y1 (two per note).
    private static final String[] NAMES = {"1000_f", "1000_f_old", "100_f", "100_f_old", "10_f", "10_f_old",
            "20_f", "20_f_old", "5000_f", "500_f", "500_f_old", "50_f", "50_f_old"};
    private static final int[][] BOXES = {
            {353, 7, 455, 22, 22, 172, 123, 187}, {5, 22, 90, 34, 289, 168, 375, 181},
            {353, 16, 453, 31, 30, 192, 130, 207}, {51, 51, 123, 67, 357, 175, 430, 191},
            {324, 12, 460, 31, 16, 237, 154, 255}, {46, 75, 163, 93, 375, 186, 456, 206},
            {332, 17, 447, 34, 24, 216, 140, 234}, {339, 9, 442, 25, 17, 227, 120, 244},
            {372, 9, 459, 24, 23, 161, 111, 174}, {364, 2, 460, 17, 23, 175, 118, 191},
            {43, 25, 123, 37, 294, 148, 376, 161}, {340, 14, 462, 32, 20, 202, 141, 220},
            {20, 44, 128, 58, 279, 179, 386, 193}};

    private static final int COLS = 8, ROWS = 4, N = 7;

    private static final class Front {
        int amount, w, h; int[] box;
        float[] x = new float[COLS * ROWS * N * N], y = new float[x.length], v = new float[x.length];
    }

    private final List<Front> fronts = new ArrayList<>();

    /** name is the file name without ".jpg"; pictures without known serial boxes are ignored. */
    public void add(String name, byte[] gray, int w, int h) {
        int at = -1;
        for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(name)) at = i;
        if (at < 0) return;
        Front f = new Front();
        f.amount = Integer.parseInt(name.substring(0, name.indexOf('_')));
        f.w = w; f.h = h; f.box = BOXES[at];
        int k = 0;
        for (int by = 0; by < ROWS; by++)
            for (int bx = 0; bx < COLS; bx++)
                for (int j = 0; j < N; j++)
                    for (int i = 0; i < N; i++, k++) {
                        float px = (bx + (i + 0.5f) / N) * w / COLS, py = (by + (j + 0.5f) / N) * h / ROWS;
                        f.x[k] = px; f.y[k] = py;
                        // Average a small area so a pixel or two of error does not matter.
                        f.v[k] = mean(gray, w, h, px, py, w / (2f * COLS * N));
                    }
        fronts.add(f);
    }

    public int size() { return fronts.size(); }

    private static float mean(byte[] g, int w, int h, float x, float y, float r) {
        float sum = 0;
        for (int j = -1; j <= 1; j++)
            for (int i = -1; i <= 1; i++) {
                int u = Math.max(0, Math.min(w - 1, Math.round(x + i * r))), v = Math.max(0, Math.min(h - 1, Math.round(y + j * r)));
                sum += g[v * w + u] & 255;
            }
        return sum / 9;
    }

    /**
     * cx, cy: centre of the serial number in the picture; length: its length in pixels; angle: its
     * slant in radians. Returns null unless one note fits clearly better than every other amount.
     */
    public Result match(byte[] gray, int w, int h, float cx, float cy, float length, float angle) {
        if (length < 20) return null;
        float[] best = new float[fronts.size()];
        for (int i = 0; i < fronts.size(); i++) {
            Front f = fronts.get(i);
            float top = -1;
            for (int b = 0; b < 2; b++) top = Math.max(top, fit(f, b * 4, gray, w, h, cx, cy, length, angle));
            best[i] = top;
        }
        int first = -1;
        for (int i = 0; i < best.length; i++) if (first < 0 || best[i] > best[first]) first = i;
        if (first < 0) return null;
        float other = 0;
        for (int i = 0; i < best.length; i++)
            if (fronts.get(i).amount != fronts.get(first).amount) other = Math.max(other, best[i]);
        float lead = best[first] - other;
        if (best[first] < 0.52f || lead < 0.13f) return null;
        return new Result(fronts.get(first).amount, best[first], lead);
    }

    // Places the picture by the serial box, then nudges position, size and slant while the likeness rises.
    private float fit(Front f, int o, byte[] gray, int w, int h, float cx, float cy, float length, float angle) {
        float bx = (f.box[o] + f.box[o + 2]) / 2f, by = (f.box[o + 1] + f.box[o + 3]) / 2f;
        float scale = length / (f.box[o + 2] - f.box[o]);
        float[] p = {cx, cy, scale, angle};
        float line = length * 0.14f;
        float[] step = {line * 0.6f, line * 0.4f, scale * 0.05f, 0.035f};
        float score = score(f, bx, by, gray, w, h, p, 3);
        if (score < 0.05f) return score;
        for (int round = 0; round < 4; round++) {
            for (int pass = 0; pass < 3; pass++) {
                boolean moved = false;
                for (int d = 0; d < 4; d++) {
                    for (int sign = -1; sign <= 1; sign += 2) {
                        float[] q = p.clone();
                        q[d] += sign * step[d];
                        float s = score(f, bx, by, gray, w, h, q, round < 2 ? 3 : 1);
                        if (s > score) { score = s; p = q; moved = true; break; }
                    }
                }
                if (!moved) break;
            }
            for (int d = 0; d < 4; d++) step[d] *= 0.55f;
            if (round == 1) score = score(f, bx, by, gray, w, h, p, 1);
        }
        return score;
    }

    // Mean block by block correlation; every stride-th sample is used while searching.
    private static float score(Front f, float bx, float by, byte[] g, int w, int h, float[] p, int stride) {
        float c = (float) Math.cos(p[3]) * p[2], s = (float) Math.sin(p[3]) * p[2];
        float total = 0;
        int blocks = 0;
        for (int block = 0; block < COLS * ROWS; block++) {
            float sa = 0, sb = 0, saa = 0, sbb = 0, sab = 0;
            int count = 0, tried = 0;
            for (int i = block * N * N; i < (block + 1) * N * N; i += stride) {
                tried++;
                float dx = f.x[i] - bx, dy = f.y[i] - by;
                float u = p[0] + c * dx - s * dy, v = p[1] + s * dx + c * dy;
                int iu = (int) u, iv = (int) v;
                if (iu < 1 || iv < 1 || iu >= w - 1 || iv >= h - 1) continue;
                int k = iv * w + iu;
                float b = ((g[k] & 255) * 4 + (g[k - 1] & 255) + (g[k + 1] & 255) + (g[k - w] & 255) + (g[k + w] & 255)) / 8f;
                float a = f.v[i];
                sa += a; sb += b; saa += a * a; sbb += b * b; sab += a * b; count++;
            }
            if (count < tried * 3 / 4) continue;
            float va = saa - sa * sa / count, vb = sbb - sb * sb / count;
            if (va / count < 40) continue;
            total += vb > 1 ? (sab - sa * sb / count) / (float) Math.sqrt(va * vb) : 0;
            blocks++;
        }
        return blocks < 9 ? 0 : total / blocks;
    }
}
