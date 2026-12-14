package dev.droiddisasm.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import dev.droiddisasm.R;
import dev.droiddisasm.analysis.Library;
import dev.droiddisasm.elf.ElfSection;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Thin file map drawn above the tab strip. */
public final class NavBandView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path marker = new Path();
    private final List<ElfSection> sections = new ArrayList<>();

    private long start;
    private long span;
    private long cursor = -1;
    private OnAddressClickListener listener;

    public interface OnAddressClickListener {
        void onAddressClick(long address);
    }

    public NavBandView(Context context) {
        this(context, null);
    }

    public NavBandView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        paint.setStyle(Paint.Style.FILL);
    }

    public void setOnAddressClickListener(OnAddressClickListener listener) {
        this.listener = listener;
    }

    public void setLibrary(Library library) {
        sections.clear();
        if (library != null) {
            for (ElfSection section : library.elf().sections()) {
                if (!section.isAllocated() || section.size == 0) continue;
                sections.add(section);
            }
            Collections.sort(sections, Comparator.comparingLong(section -> section.address));
            if (!sections.isEmpty()) {
                start = sections.get(0).address;
                ElfSection last = sections.get(sections.size() - 1);
                span = Math.max(1, last.address + last.size - start);
            }
        }
        invalidate();
    }

    public void setCursor(long address) {
        cursor = address;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (sections.isEmpty() || span <= 0) {
            paint.setColor(color(R.color.ab_header));
            canvas.drawRect(0, 0, width, height, paint);
            return;
        }

        float lastEnd = 0;
        for (ElfSection section : sections) {
            float left = (section.address - start) * (float) width / span;
            float right = (section.address + section.size - start) * (float) width / span;
            if (right - left < 1f) right = left + 1f;
            if (left < lastEnd) left = lastEnd;
            if (left > width) break;
            paint.setColor(colorFor(section));
            canvas.drawRect(left, 0, Math.min(right, width), height, paint);
            lastEnd = right;
        }

        if (cursor >= start && cursor < start + span) {
            float x = (cursor - start) * (float) width / span;
            float half = Math.max(4f, height * 0.35f);
            float base = height - 1f;
            marker.reset();
            marker.moveTo(x, base);
            marker.lineTo(x - half, base);
            marker.lineTo(x, base - half * 1.2f);
            marker.close();
            paint.setColor(color(R.color.ab_name));
            canvas.drawPath(marker, paint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_UP && span > 0) {
            float fraction = event.getX() / Math.max(1, getWidth());
            long address = start + (long) (fraction * span);
            if (listener != null) listener.onAddressClick(address);
            return true;
        }
        return super.onTouchEvent(event);
    }

    private int colorFor(ElfSection section) {
        String name = section.name;
        if (name.contains("plt")) return color(R.color.band_plt);
        if (section.isExecutable()) return color(R.color.band_code);
        if (name.contains("rodata")) return color(R.color.band_rodata);
        if (section.isWritable()) return color(R.color.band_data);
        return color(R.color.band_other);
    }

    private int color(int id) {
        return ContextCompat.getColor(getContext(), id);
    }
}
