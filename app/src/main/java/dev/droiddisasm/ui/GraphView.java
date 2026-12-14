package dev.droiddisasm.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import dev.droiddisasm.R;
import dev.droiddisasm.analysis.Function;
import dev.droiddisasm.analysis.Instruction;
import dev.droiddisasm.analysis.Library;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/** Control-flow graph: basic blocks, layered layout, coloured wires. */
public final class GraphView extends View {

    private static final int MAX_BLOCKS = 160;
    private static final int MAX_INSTRUCTIONS = 12_000;
    private static final int LINES_PER_BLOCK = 14;

    private static final int EDGE_ALWAYS = 0;
    private static final int EDGE_TAKEN = 1;
    private static final int EDGE_NOT_TAKEN = 2;
    private static final int EDGE_CALL = 3;

    public interface OnBlockClickListener {
        void onBlockClick(long address);
    }

    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint smallPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path edgePath = new Path();
    private final Path arrowPath = new Path();

    private final List<Block> blocks = new ArrayList<>();
    private final List<Edge> edges = new ArrayList<>();
    private final Map<Long, Block> blockAt = new HashMap<>();

    private Library library;
    private Function function;
    private boolean callsMode;
    private boolean tooLarge;
    private int totalBlocks;

    private float scale = 1f;
    private float offsetX;
    private float offsetY;
    private float contentWidth;
    private float contentHeight;
    private boolean fitted;

    private Block selected;
    private OnBlockClickListener listener;

    private float lastX;
    private float lastY;
    private long downTime;
    private float downX;
    private float downY;
    private long lastTapTime;
    private float lastTapX;
    private float lastTapY;

    public GraphView(Context context) {
        this(context, null);
    }

    public GraphView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        textPaint.setTypeface(android.graphics.Typeface.MONOSPACE);
        textPaint.setTextSize(18f);
        textPaint.setColor(ContextCompat.getColor(context, R.color.ab_text));
        smallPaint.setTypeface(android.graphics.Typeface.MONOSPACE);
        smallPaint.setTextSize(16f);
        smallPaint.setColor(ContextCompat.getColor(context, R.color.ab_dim));
        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(1.5f);
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeWidth(2f);
        arrowPath.setFillType(Path.FillType.EVEN_ODD);
        fillPaint.setStyle(Paint.Style.FILL);
        setBackgroundColor(ContextCompat.getColor(context, R.color.ab_background));
    }

    public void setLibrary(Library library) {
        this.library = library;
        invalidate();
    }

    public void setFunction(Function function) {
        this.function = function;
        fitted = false;
        build();
        invalidate();
    }

    public void setCallsMode(boolean callsMode) {
        this.callsMode = callsMode;
        fitted = false;
        build();
        invalidate();
    }

    public void setOnBlockClickListener(OnBlockClickListener listener) {
        this.listener = listener;
    }

    // ---------------------------------------------------------------- building

    private void build() {
        blocks.clear();
        edges.clear();
        blockAt.clear();
        selected = null;
        tooLarge = false;
        totalBlocks = 0;
        contentWidth = 0;
        contentHeight = 0;
        if (library == null || function == null) return;

        if (callsMode) {
            buildCalls();
            return;
        }

        List<Instruction> instructions = library.disassembler()
                .decode(function.start, MAX_INSTRUCTIONS, function.thumb);
        if (instructions.isEmpty()) return;

        TreeSet<Long> leaders = new TreeSet<>();
        leaders.add(function.start);
        for (Instruction instruction : instructions) {
            if (instruction.address < function.start || instruction.address >= function.end) continue;
            if (instruction.branchTarget >= function.start
                    && instruction.branchTarget < function.end) {
                leaders.add(instruction.branchTarget);
            }
            if (instruction.branch || instruction.returns) {
                long next = instruction.address + instruction.size;
                if (next < function.end) leaders.add(next);
            }
        }

        List<Instruction> current = new ArrayList<>();
        long start = function.start;
        for (Instruction instruction : instructions) {
            if (instruction.address < function.start || instruction.address >= function.end) break;
            if (instruction.address != start && leaders.contains(instruction.address)
                    && !current.isEmpty()) {
                addBlock(start, current);
                current = new ArrayList<>();
                start = instruction.address;
            }
            current.add(instruction);
            if (instruction.branch || instruction.returns) {
                addBlock(start, current);
                current = new ArrayList<>();
                start = instruction.address + instruction.size;
            }
        }
        if (!current.isEmpty()) addBlock(start, current);

        totalBlocks = blocks.size();
        if (blocks.size() > MAX_BLOCKS) {
            tooLarge = true;
            blocks.clear();
            edges.clear();
            blockAt.clear();
            return;
        }

        connectBlocks();
        layout();
    }

    private void addBlock(long start, List<Instruction> instructions) {
        if (instructions.isEmpty()) return;
        Block block = new Block();
        block.start = start;
        block.end = instructions.get(instructions.size() - 1).address
                + instructions.get(instructions.size() - 1).size;
        block.instructions.addAll(instructions);
        blocks.add(block);
        blockAt.put(start, block);
    }

    private void connectBlocks() {
        for (Block block : blocks) {
            Instruction last = block.instructions.get(block.instructions.size() - 1);
            long fallthrough = last.address + last.size;
            Block next = blockAt.get(fallthrough);
            if (last.returns) continue;
            if (last.call) {
                if (next != null) edges.add(new Edge(block, next, EDGE_CALL));
                continue;
            }
            if (last.branch) {
                Block target = blockAt.get(last.branchTarget);
                if (target != null) {
                    edges.add(new Edge(block, target,
                            last.conditional ? EDGE_TAKEN : EDGE_ALWAYS));
                }
                if (last.conditional && next != null) {
                    edges.add(new Edge(block, next, EDGE_NOT_TAKEN));
                }
                continue;
            }
            if (next != null) edges.add(new Edge(block, next, EDGE_ALWAYS));
        }
    }

    private void layout() {
        Map<Block, Integer> depth = new LinkedHashMap<>();
        List<Block> queue = new ArrayList<>();
        Block entry = blockAt.get(function.start);
        if (entry == null && !blocks.isEmpty()) entry = blocks.get(0);
        if (entry == null) return;
        depth.put(entry, 0);
        queue.add(entry);
        for (int index = 0; index < queue.size(); index++) {
            Block block = queue.get(index);
            int level = depth.get(block);
            for (Edge edge : edges) {
                if (edge.from != block) continue;
                if (edge.kind == EDGE_CALL) continue;
                Block target = edge.to;
                Integer old = depth.get(target);
                if (old == null) {
                    depth.put(target, level + 1);
                    queue.add(target);
                }
            }
        }
        for (Block block : blocks) depth.putIfAbsent(block, 0);

        Map<Integer, List<Block>> rows = new LinkedHashMap<>();
        int maxDepth = 0;
        for (Block block : blocks) {
            int level = depth.get(block);
            if (level > maxDepth) maxDepth = level;
            rows.computeIfAbsent(level, key -> new ArrayList<>()).add(block);
        }

        float charWidth = textPaint.measureText("M");
        float lineHeight = 21f;
        float padding = 9f;
        for (Block block : blocks) {
            int longest = 0;
            block.lines.clear();
            block.lines.add(String.format(Locale.US, "%X", block.start));
            int limit = Math.min(block.instructions.size(), LINES_PER_BLOCK);
            for (int i = 0; i < limit; i++) {
                String line = block.instructions.get(i).text();
                if (line.length() > 34) line = line.substring(0, 33) + "…";
                block.lines.add(line);
                longest = Math.max(longest, line.length());
            }
            if (block.instructions.size() > limit) {
                block.lines.add("… " + (block.instructions.size() - limit) + " more");
            }
            for (String line : block.lines) longest = Math.max(longest, line.length());
            block.width = Math.max(110f, longest * charWidth + padding * 2);
            block.height = block.lines.size() * lineHeight + padding * 2;
        }

        float gapX = 34f;
        float gapY = 64f;
        float width = 0;
        for (List<Block> row : rows.values()) {
            float rowWidth = 0;
            for (Block block : row) rowWidth += block.width;
            rowWidth += gapX * Math.max(0, row.size() - 1);
            width = Math.max(width, rowWidth);
        }

        float y = 20f;
        for (int level = 0; level <= maxDepth; level++) {
            List<Block> row = rows.get(level);
            if (row == null) continue;
            float rowWidth = 0;
            for (Block block : row) rowWidth += block.width;
            rowWidth += gapX * Math.max(0, row.size() - 1);
            float x = (width - rowWidth) / 2f;
            float rowHeight = 0;
            for (Block block : row) {
                block.x = x;
                block.y = y;
                x += block.width + gapX;
                rowHeight = Math.max(rowHeight, block.height);
            }
            y += rowHeight + gapY;
        }

        contentWidth = width + 40f;
        contentHeight = y - gapY + 20f;
    }

    private void buildCalls() {
        float charWidth = textPaint.measureText("M");
        Block center = new Block();
        center.start = function.start;
        center.isCenter = true;
        center.lines.add(library.nameOf(function));
        center.lines.add(String.format(Locale.US, "%X .. %X", function.start, function.end));
        center.width = 260f;
        center.height = 70f;
        blocks.add(center);
        blockAt.put(function.start, center);

        List<Long> callees = new ArrayList<>();
        List<Instruction> instructions = library.disassembler()
                .decode(function.start, MAX_INSTRUCTIONS, function.thumb);
        for (Instruction instruction : instructions) {
            if (instruction.address >= function.end) break;
            if (instruction.call && instruction.branchTarget >= 0
                    && !callees.contains(instruction.branchTarget)) {
                callees.add(instruction.branchTarget);
                if (callees.size() >= 24) break;
            }
        }

        List<Long> callers = new ArrayList<>();
        long scanned = 0;
        for (Function candidate : library.functions()) {
            if (candidate.start == function.start) continue;
            if (scanned > 400_000L || callers.size() >= 16) break;
            List<Instruction> candidateInstructions = library.disassembler()
                    .decode(candidate.start, 4000, candidate.thumb);
            for (Instruction instruction : candidateInstructions) {
                scanned++;
                if (instruction.address >= candidate.end) break;
                if (instruction.call && instruction.branchTarget == function.start) {
                    callers.add(candidate.start);
                    break;
                }
            }
        }

        float y = 20f;
        float centerX = contentWidth = 900f;
        center.x = centerX / 2 - center.width / 2;
        center.y = 20f + callers.size() * 46f;
        center.isCenter = true;
        y = center.y + center.height + 40f;

        for (int i = 0; i < callers.size(); i++) {
            Block block = new Block();
            block.start = callers.get(i);
            block.lines.add(library.nameAt(block.start));
            block.width = Math.max(120f, block.lines.get(0).length() * charWidth + 18f);
            block.height = 28f;
            block.x = 20f + (i % 4) * 220f;
            block.y = 20f + (i / 4) * 46f;
            blocks.add(block);
            edges.add(new Edge(block, center, EDGE_CALL));
        }

        for (int i = 0; i < callees.size(); i++) {
            Block block = new Block();
            block.start = callees.get(i);
            block.lines.add(library.nameAt(block.start));
            block.width = Math.max(120f, block.lines.get(0).length() * charWidth + 18f);
            block.height = 28f;
            block.x = 20f + (i % 4) * 220f;
            block.y = center.y + center.height + 50f + (i / 4) * 46f;
            blocks.add(block);
            edges.add(new Edge(center, block, EDGE_CALL));
        }
        contentWidth = 900f;
        contentHeight = center.y + center.height + 70f
                + (Math.max(1, callees.size()) + 3) / 4 * 46f + 30f;
        if (callees.isEmpty() && callers.isEmpty()) contentHeight = center.y + center.height + 60f;
        totalBlocks = blocks.size();
        fitted = false;
    }

    // ----------------------------------------------------------------- drawing

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (library == null) {
            canvas.drawText("Open a library first.", 24f, 48f, textPaint);
            return;
        }
        if (function == null) {
            canvas.drawText("Select a function.", 24f, 48f, textPaint);
            return;
        }
        if (tooLarge) {
            String message = String.format(Locale.US,
                    "Too large: %d blocks. Use Disassembly.", totalBlocks);
            canvas.drawText(message, 24f, 48f, textPaint);
            return;
        }
        if (!fitted && getWidth() > 0) fit();
        if (blocks.isEmpty()) {
            canvas.drawText("No blocks.", 24f, 48f, textPaint);
            return;
        }

        canvas.save();
        canvas.translate(offsetX, offsetY);
        canvas.scale(scale, scale);

        for (Edge edge : edges) drawEdge(canvas, edge);
        for (Block block : blocks) drawBlock(canvas, block);

        canvas.restore();

        if (callsMode) {
            smallPaint.setColor(ContextCompat.getColor(getContext(), R.color.ab_dim));
            canvas.drawText("calls mode · drag to pan · pinch to zoom", 20f,
                    getHeight() - 20f, smallPaint);
        }
    }

    private void drawBlock(Canvas canvas, Block block) {
        RectF rect = new RectF(block.x, block.y, block.x + block.width,
                block.y + block.height);
        fillPaint.setColor(block.isCenter
                ? ContextCompat.getColor(getContext(), R.color.ab_selection)
                : ContextCompat.getColor(getContext(), R.color.ab_panel));
        canvas.drawRoundRect(rect, 3f, 3f, fillPaint);
        boxPaint.setColor(block == selected
                ? ContextCompat.getColor(getContext(), R.color.ab_accent)
                : block.isCenter
                ? ContextCompat.getColor(getContext(), R.color.ab_keyword)
                : ContextCompat.getColor(getContext(), R.color.ab_border));
        boxPaint.setStrokeWidth(block == selected ? 3f : 1.5f);
        canvas.drawRoundRect(rect, 3f, 3f, boxPaint);

        float x = block.x + 9f;
        float y = block.y + 9f + textPaint.getTextSize();
        for (int i = 0; i < block.lines.size(); i++) {
            if (i == 0) {
                textPaint.setColor(ContextCompat.getColor(getContext(),
                        block.isCenter ? R.color.ab_name : R.color.ab_address));
            } else if (i == block.lines.size() - 1 && block.lines.get(i).startsWith("…")) {
                textPaint.setColor(ContextCompat.getColor(getContext(), R.color.ab_dim));
            } else {
                textPaint.setColor(ContextCompat.getColor(getContext(), R.color.ab_text));
            }
            canvas.drawText(block.lines.get(i), x, y, textPaint);
            y += 21f;
        }
    }

    private void drawEdge(Canvas canvas, Edge edge) {
        Block from = edge.from;
        Block to = edge.to;
        float sx = from.x + from.width / 2f;
        float sy = from.y + from.height;
        float tx = to.x + to.width / 2f;
        float ty = to.y;
        edgePath.reset();
        edgePath.moveTo(sx, sy);
        if (ty > sy + 4f) {
            float mid = sy + (ty - sy) * 0.55f;
            edgePath.lineTo(sx, mid);
            edgePath.lineTo(tx, mid);
            edgePath.lineTo(tx, ty);
        } else {
            float side = tx >= sx ? from.x + from.width + 14f : from.x - 14f;
            edgePath.lineTo(sx, sy + 14f);
            edgePath.lineTo(side, sy + 14f);
            edgePath.lineTo(side, ty - 14f);
            edgePath.lineTo(tx, ty - 14f);
            edgePath.lineTo(tx, ty);
        }

        int color;
        switch (edge.kind) {
            case EDGE_TAKEN:
                color = ContextCompat.getColor(getContext(), R.color.ab_edge_taken);
                break;
            case EDGE_NOT_TAKEN:
                color = ContextCompat.getColor(getContext(), R.color.ab_edge_not_taken);
                break;
            case EDGE_CALL:
                color = ContextCompat.getColor(getContext(), R.color.ab_accent);
                break;
            default:
                color = ContextCompat.getColor(getContext(), R.color.ab_edge);
                break;
        }
        edgePaint.setColor(color);
        edgePaint.setAlpha(220);
        canvas.drawPath(edgePath, edgePaint);

        arrowPath.reset();
        arrowPath.moveTo(tx, ty);
        arrowPath.lineTo(tx - 5f, ty - 9f);
        arrowPath.lineTo(tx + 5f, ty - 9f);
        arrowPath.close();
        fillPaint.setColor(color);
        canvas.drawPath(arrowPath, fillPaint);
    }

    private void fit() {
        fitted = true;
        if (boxesEmpty()) return;
        float availableWidth = Math.max(1f, getWidth() - 24f);
        float availableHeight = Math.max(1f, getHeight() - 24f);
        float scaleX = availableWidth / Math.max(1f, contentWidth);
        float scaleY = availableHeight / Math.max(1f, contentHeight);
        scale = Math.min(1.2f, Math.min(scaleX, scaleY));
        if (scale < 0.05f) scale = 0.05f;
        offsetX = (getWidth() - contentWidth * scale) / 2f;
        offsetY = (getHeight() - contentHeight * scale) / 2f;
        if (offsetY < 12f) offsetY = 12f;
    }

    private boolean boxesEmpty() {
        return blocks.isEmpty();
    }

    // ------------------------------------------------------------ interaction

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = event.getX();
                downY = lastY = event.getY();
                downTime = System.currentTimeMillis();
                return true;
            case MotionEvent.ACTION_POINTER_DOWN: {
                float dx = event.getX(0) - event.getX(1);
                float dy = event.getY(0) - event.getY(1);
                lastX = (float) Math.hypot(dx, dy);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (event.getPointerCount() == 2) {
                    float dx = event.getX(0) - event.getX(1);
                    float dy = event.getY(0) - event.getY(1);
                    float distance = (float) Math.hypot(dx, dy);
                    if (lastX > 0) {
                        float factor = distance / lastX;
                        float newScale = Math.max(0.05f, Math.min(4f, scale * factor));
                        float cx = (event.getX(0) + event.getX(1)) / 2f;
                        float cy = (event.getY(0) + event.getY(1)) / 2f;
                        float worldX = (cx - offsetX) / scale;
                        float worldY = (cy - offsetY) / scale;
                        scale = newScale;
                        offsetX = cx - worldX * scale;
                        offsetY = cy - worldY * scale;
                        invalidate();
                    }
                    lastX = distance;
                } else {
                    offsetX += event.getX() - lastX;
                    offsetY += event.getY() - lastY;
                    lastX = event.getX();
                    lastY = event.getY();
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                long elapsed = System.currentTimeMillis() - downTime;
                if (Math.hypot(dx, dy) < ViewConfiguration.get(getContext())
                        .getScaledTouchSlop() && elapsed < 250) {
                    long now = System.currentTimeMillis();
                    if (now - lastTapTime < 350
                            && Math.hypot(event.getX() - lastTapX,
                            event.getY() - lastTapY) < 40f) {
                        fit();
                        lastTapTime = 0;
                    } else {
                        lastTapTime = now;
                        lastTapX = event.getX();
                        lastTapY = event.getY();
                        Block hit = hitTest(event.getX(), event.getY());
                        if (hit != null) {
                            selected = hit;
                            if (listener != null) listener.onBlockClick(hit.start);
                            invalidate();
                        }
                    }
                }
                return true;
            }
            default:
                return super.onTouchEvent(event);
        }
    }

    private Block hitTest(float screenX, float screenY) {
        float x = (screenX - offsetX) / scale;
        float y = (screenY - offsetY) / scale;
        for (Block block : blocks) {
            if (x >= block.x && x <= block.x + block.width
                    && y >= block.y && y <= block.y + block.height) {
                return block;
            }
        }
        return null;
    }

    private static final class Block {
        long start;
        long end;
        final List<Instruction> instructions = new ArrayList<>();
        final List<String> lines = new ArrayList<>();
        float x;
        float y;
        float width;
        float height;
        boolean isCenter;
    }

    private static final class Edge {
        final Block from;
        final Block to;
        final int kind;

        Edge(Block from, Block to, int kind) {
            this.from = from;
            this.to = to;
            this.kind = kind;
        }
    }
}
