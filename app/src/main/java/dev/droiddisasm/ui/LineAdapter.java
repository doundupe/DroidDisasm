package dev.droiddisasm.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import dev.droiddisasm.R;

/** Recycled monospace line list used by every browser tab. */
public final class LineAdapter extends BaseAdapter {

    public interface Source {
        int count();

        CharSequence line(int index);

        long addressAt(int index);
    }

    public interface OnLineClickListener {
        void onLineClick(int position, long address);
    }

    private final Context context;
    private Source source;
    private OnLineClickListener listener;
    private int selected = -1;
    private float textSizeSp = 11f;

    public LineAdapter(Context context) {
        this.context = context;
    }

    public void setSource(Source source) {
        this.source = source;
        this.selected = -1;
        notifyDataSetChanged();
    }

    public void setOnLineClickListener(OnLineClickListener listener) {
        this.listener = listener;
    }

    public void setSelected(int position) {
        this.selected = position;
        notifyDataSetChanged();
    }

    public void setTextSizeSp(float textSizeSp) {
        this.textSizeSp = textSizeSp;
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return source == null ? 0 : source.count();
    }

    @Override
    public Object getItem(int position) {
        return position;
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        TextView textView = convertView instanceof TextView
                ? (TextView) convertView : new TextView(context);
        if (convertView == null) {
            textView.setTypeface(Typeface.MONOSPACE);
            textView.setTextColor(ContextCompat.getColor(context, R.color.ab_text));
            float density = context.getResources().getDisplayMetrics().density;
            int horizontal = Math.round(6f * density);
            int vertical = Math.round(1f * density);
            textView.setPadding(horizontal, vertical, horizontal, vertical);
        }
        textView.setTextSize(textSizeSp);
        textView.setText(source == null ? "" : source.line(position));
        textView.setBackgroundColor(position == selected
                ? ContextCompat.getColor(context, R.color.ab_selection) : 0);
        textView.setClickable(false);
        textView.setFocusable(false);
        textView.setTag(position);
        return textView;
    }
}
