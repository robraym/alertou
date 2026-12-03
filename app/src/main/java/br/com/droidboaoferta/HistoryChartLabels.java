package br.com.droidboaoferta;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import java.util.ArrayList;
import java.util.List;

final class HistoryChartLabels {
    static void draw(Context context, Canvas canvas, Paint paint, float[] xs, float[] ys,
                     double[] values, String[] texts) {
        if (values.length == 0) return;
        int first = -1, last = -1, min = -1, max = -1;
        for (int i = 0; i < values.length; i++) {
            if (!Double.isFinite(values[i])) continue;
            if (first < 0) { first = i; min = i; max = i; }
            last = i;
            if (values[i] < values[min]) min = i;
            if (values[i] > values[max]) max = i;
        }
        if (first < 0) return;
        float density = context.getResources().getDisplayMetrics().density;
        List<RectF> occupied = new ArrayList<>();
        int originalColor = paint.getColor();
        List<Integer> indices = new ArrayList<>();
        indices.add(min);
        indices.add(max);
        indices.add(last);
        indices.add(first);
        List<int[]> intervals = new ArrayList<>();
        intervals.add(new int[]{first, last});
        for (int interval = 0; interval < intervals.size(); interval++) {
            int start = intervals.get(interval)[0], end = intervals.get(interval)[1];
            if (end - start <= 1) continue;
            int middle = start + (end - start) / 2;
            indices.add(middle);
            intervals.add(new int[]{start, middle});
            intervals.add(new int[]{middle, end});
        }
        for (int index : indices) {
            if (!Double.isFinite(values[index])) continue;
            float half = paint.measureText(texts[index]) / 2f;
            float center = Math.max(half, Math.min(canvas.getWidth() - half, xs[index]));
            float baseline = ys[index] - 13 * density;
            RectF bounds = new RectF(center - half - 3 * density, baseline + paint.ascent(),
                    center + half + 3 * density, baseline + paint.descent());
            boolean overlaps = false;
            for (RectF previous : occupied) {
                if (RectF.intersects(bounds, previous)) { overlaps = true; break; }
            }
            if (overlaps) continue;
            int color = originalColor;
            if (values[min] < values[max]) {
                if (values[index] == values[min]) color = context.getColor(R.color.danger);
                else if (values[index] == values[max]) color = context.getColor(R.color.action_green);
            }
            paint.setColor(color);
            canvas.drawText(texts[index], center, baseline, paint);
            occupied.add(bounds);
        }
        paint.setColor(originalColor);
    }

    private HistoryChartLabels() {}
}
