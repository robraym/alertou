package br.com.droidboaoferta;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;

/** Diálogo simples de atualização: mensagem, detalhe e progresso do download. */
final class AppUpdateDialog extends AlertDialog {
    final TextView message;
    final TextView detail;
    private final ProgressBar progress;
    private final TextView transferSize;

    AppUpdateDialog(Context context) {
        super(context);
        setTitle(R.string.app_update);
        int pad = (int) (24 * context.getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad / 2, pad, 0);
        message = new TextView(context);
        message.setTextSize(16);
        root.addView(message);
        progress = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(-1, -2);
        barParams.topMargin = pad / 2;
        root.addView(progress, barParams);
        transferSize = new TextView(context);
        transferSize.setTextSize(12);
        root.addView(transferSize);
        detail = new TextView(context);
        detail.setTextSize(13);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(-1, -2);
        detailParams.topMargin = pad / 2;
        root.addView(detail, detailParams);
        setView(root);
        setButton(BUTTON_POSITIVE, context.getString(R.string.install_apk_update), (d, w) -> { });
        setButton(BUTTON_NEGATIVE, context.getString(R.string.cancel_apk_download), (d, w) -> { });
    }

    void setProgressState(boolean indeterminate, int percent, CharSequence size) {
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(indeterminate);
        progress.setProgress(percent);
        transferSize.setText(size);
        transferSize.setVisibility(size == null || size.length() == 0 ? View.GONE : View.VISIBLE);
    }

    void hideProgress() {
        progress.setVisibility(View.GONE);
        transferSize.setVisibility(View.GONE);
    }
}
