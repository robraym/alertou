package br.com.droidboaoferta;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class PropertyPriceTrendView extends View {
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final NumberFormat currency = CurrencyTextFormatter.displayFormatter();
    private final SimpleDateFormat date = new SimpleDateFormat("dd/MM", new Locale("pt", "BR"));
    private List<PropertyHistoryPoint> points = new ArrayList<>();

    PropertyPriceTrendView(Context context) {
        super(context);
        setMinimumHeight(dp(210));
        currency.setMaximumFractionDigits(0);
        line.setColor(AccentColorController.getPrimaryColor(context));
        line.setStrokeWidth(getResources().getDisplayMetrics().density * 1.5f);
        line.setStyle(Paint.Style.STROKE);
        dot.setColor(AccentColorController.getPrimaryColor(context));
        label.setColor(context.getColor(R.color.text_secondary));
        label.setTextSize(dp(11));
        label.setTextAlign(Paint.Align.CENTER);
    }

    void setPoints(List<PropertyHistoryPoint> values) {
        points = values == null ? new ArrayList<>() : values;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (points.isEmpty()) {
            return;
        }
        float left = dp(48);
        float right = getWidth() - dp(48);
        float top = dp(50);
        float bottom = getHeight() - dp(48);
        double minimum = Double.MAX_VALUE;
        double maximum = -Double.MAX_VALUE;
        for (PropertyHistoryPoint point : points) {
            minimum = Math.min(minimum, point.getPrice());
            maximum = Math.max(maximum, point.getPrice());
        }
        if (maximum == minimum) {
            double margin = Math.max(1d, maximum * 0.03d);
            maximum += margin;
            minimum -= margin;
        }
        path.reset();
        for (int index = 0; index < points.size(); index++) {
            float x = xAt(index, left, right);
            float y = (float) (bottom - (points.get(index).getPrice() - minimum)
                    / (maximum - minimum) * (bottom - top));
            if (index == 0) {
                path.moveTo(x, y);
            } else {
                path.lineTo(x, y);
            }
        }
        canvas.drawPath(path, line);
        float[] xs = new float[points.size()], ys = new float[points.size()];
        double[] values = new double[points.size()];
        String[] texts = new String[points.size()];
        for (int index = 0; index < points.size(); index++) {
            PropertyHistoryPoint point = points.get(index);
            float x = xAt(index, left, right);
            float y = (float) (bottom - (point.getPrice() - minimum)
                    / (maximum - minimum) * (bottom - top));
            canvas.drawCircle(x, y, getResources().getDisplayMetrics().density * 2f, dot);
            xs[index] = x;
            ys[index] = y;
            values[index] = point.getPrice();
            texts[index] = currency.format(point.getPrice());
            if (index == 0 || index == points.size() - 1) {
                if (points.size() > 1 && index == 0) {
                    canvas.drawText(getContext().getString(R.string.property_history_chart_old_price),
                            x, y - dp(28), label);
                } else if (points.size() > 1 && index == points.size() - 1) {
                    canvas.drawText(getContext().getString(R.string.property_history_chart_new_price),
                            x, y - dp(28), label);
                }
                canvas.drawText(date.format(point.getObservedAt()), x, bottom + dp(27), label);
            }
        }
        HistoryChartLabels.draw(getContext(), canvas, label, xs, ys, values, texts);
    }

    private float xAt(int index, float left, float right) {
        return points.size() == 1 ? (left + right) / 2f
                : left + (right - left) * index / (points.size() - 1f);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
