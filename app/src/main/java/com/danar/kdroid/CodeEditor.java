package com.danar.kdroid;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.text.Editable;
import android.text.InputType;
import android.text.Layout;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.widget.EditText;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Kotak kode dengan nomor baris dan pewarnaan. */
public class CodeEditor extends EditText {
    // grup 1 = teks, grup 2 = komentar, grup 3 = kata kunci
    private static final Pattern TOKENS = Pattern.compile(
            "(\"(?:\\\\.|[^\"\\\\\\n])*\"?)|(#[^\\n]*)|\\b(using|while|for|if|elif|else)\\b");
    private static final int ORANGE = 0xFFE5954A;
    private static final int GREEN = 0xFF4E8A4A;
    private static final int BLUE = 0xFF5AA9F0;

    private final Paint numbers = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int gutter;

    public CodeEditor(Context context) {
        super(context);
        float dp = getResources().getDisplayMetrics().density;
        gutter = (int) (44 * dp);
        setBackgroundColor(0xFF1E1F22);
        setTextColor(Color.rgb(212, 212, 212));
        setTextSize(15);
        setGravity(Gravity.TOP | Gravity.START);
        setPadding(gutter + (int) (8 * dp), (int) (8 * dp), (int) (8 * dp), (int) (8 * dp));
        setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        setHorizontallyScrolling(true);
        numbers.setColor(0xFF606366);
        numbers.setTextAlign(Paint.Align.RIGHT);

        addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) { }
            public void afterTextChanged(Editable s) { highlight(s); }
        });
    }

    private void highlight(Editable s) {
        for (ForegroundColorSpan span : s.getSpans(0, s.length(), ForegroundColorSpan.class)) s.removeSpan(span);
        Matcher m = TOKENS.matcher(s);
        while (m.find()) {
            int color = m.group(1) != null ? ORANGE : m.group(2) != null ? GREEN : BLUE;
            s.setSpan(new ForegroundColorSpan(color), m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        Layout layout = getLayout();
        if (layout == null) return;
        numbers.setTextSize(getTextSize());
        numbers.setTypeface(getTypeface());
        float x = getScrollX() + gutter - 6;
        for (int i = 0; i < layout.getLineCount(); i++) {
            canvas.drawText(String.valueOf(i + 1), x, layout.getLineBaseline(i) + getTotalPaddingTop(), numbers);
        }
    }
}
