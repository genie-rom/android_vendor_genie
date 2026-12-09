/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * One snapshot of the frontmost app's UI, as a compact numbered list for the
 * model. Element ids index into nodes, so tap(3) acts on exactly that node.
 */
public final class Screen {
    private static final int MAX_ELEMENTS = 120;
    private static final int MAX_VISITED = 1500;
    private static final int MAX_LABEL = 80;

    final String pkg;
    public final List<AccessibilityNodeInfo> nodes = new ArrayList<>();
    final List<String> labels = new ArrayList<>();
    /** Label plus the view's resource id, for the risk check on icon-only controls. */
    final List<String> riskTexts = new ArrayList<>();
    private final StringBuilder out = new StringBuilder();
    private int visited;
    private boolean truncated;

    private Screen(String pkg) { this.pkg = pkg; }

    /** Captures the frontmost window that is not Genie's own. */
    public static Screen capture(AccessibilityService svc) {
        AccessibilityNodeInfo root = frontRoot(svc);
        Screen s = new Screen(root == null || root.getPackageName() == null
                ? "unknown" : root.getPackageName().toString());
        s.out.append("app: ").append(s.pkg).append('\n');
        if (root == null) {
            s.out.append("(no readable window)\n");
            return s;
        }
        s.walk(root, null, 0);
        if (s.nodes.isEmpty()) s.out.append("(no elements; the app may draw its own UI, try screenshot later)\n");
        if (s.truncated) s.out.append("(more elements not shown; scroll to see them)\n");
        return s;
    }

    public String render() { return out.toString(); }

    public AccessibilityNodeInfo node(int id) {
        return id >= 1 && id <= nodes.size() ? nodes.get(id - 1) : null;
    }

    public String label(int id) {
        return id >= 1 && id <= labels.size() ? labels.get(id - 1) : "";
    }

    public String riskText(int id) {
        return id >= 1 && id <= riskTexts.size() ? riskTexts.get(id - 1) : "";
    }

    private static AccessibilityNodeInfo frontRoot(AccessibilityService svc) {
        String me = svc.getPackageName();
        List<AccessibilityWindowInfo> windows = svc.getWindows();
        AccessibilityNodeInfo fallback = null;
        // Windows come top-first. Prefer the active one, else the topmost app window.
        for (AccessibilityWindowInfo w : windows) {
            int type = w.getType();
            if (type != AccessibilityWindowInfo.TYPE_APPLICATION
                    && type != AccessibilityWindowInfo.TYPE_SYSTEM) continue;
            AccessibilityNodeInfo r = w.getRoot();
            if (r == null || r.getPackageName() == null || me.contentEquals(r.getPackageName())) continue;
            if (type == AccessibilityWindowInfo.TYPE_SYSTEM
                    && "com.android.systemui".contentEquals(r.getPackageName()) && !w.isActive()) continue;
            if (w.isActive()) return r;
            if (fallback == null && type == AccessibilityWindowInfo.TYPE_APPLICATION) fallback = r;
        }
        if (fallback != null) return fallback;
        AccessibilityNodeInfo r = svc.getRootInActiveWindow();
        return r != null && r.getPackageName() != null && !me.contentEquals(r.getPackageName()) ? r : null;
    }

    private void walk(AccessibilityNodeInfo n, String parentLabel, int depth) {
        if (n == null || depth > 40 || ++visited > MAX_VISITED) return;
        if (!n.isVisibleToUser()) return;

        boolean actionable = n.isClickable() || n.isLongClickable() || n.isEditable()
                || n.isCheckable() || n.isScrollable();
        String own = ownText(n);
        String label = own;
        if (label.isEmpty() && (n.isClickable() || n.isCheckable())) label = childText(n);
        label = clip(label);

        Rect b = new Rect();
        n.getBoundsInScreen(b);
        boolean show = !b.isEmpty() && (actionable || !label.isEmpty());
        // A plain text that only repeats its clickable parent's label adds nothing.
        if (show && !actionable && parentLabel != null && parentLabel.contains(label)) show = false;

        String passDown = parentLabel;
        if (show) {
            if (nodes.size() >= MAX_ELEMENTS) { truncated = true; return; }
            String viewId = viewIdName(n);
            nodes.add(n);
            labels.add(label);
            // send_message_button / sendButton -> "send message button" / "send Button"
            riskTexts.add(label + " " + viewId.replace('_', ' ').replaceAll("([a-z])([A-Z])", "$1 $2"));
            int id = nodes.size();
            out.append('[').append(id).append("] ").append(role(n));
            if (!label.isEmpty()) out.append(" \"").append(label.replace('\n', ' ')).append('"');
            else if (!viewId.isEmpty()) out.append(" (").append(viewId).append(')');
            String flags = flags(n);
            if (!flags.isEmpty()) out.append(" {").append(flags).append('}');
            out.append('\n');
            if (actionable) passDown = label;
        }
        for (int i = 0; i < n.getChildCount(); i++) walk(n.getChild(i), passDown, depth + 1);
    }

    /** "send_message_button" from "com.android.messaging:id/send_message_button". */
    private static String viewIdName(AccessibilityNodeInfo n) {
        String id = n.getViewIdResourceName();
        if (id == null) return "";
        int slash = id.lastIndexOf('/');
        return slash >= 0 ? id.substring(slash + 1) : id;
    }

    private static String ownText(AccessibilityNodeInfo n) {
        CharSequence t = n.getText();
        if (t == null || t.length() == 0) t = n.getContentDescription();
        if ((t == null || t.length() == 0) && n.getHintText() != null) t = n.getHintText();
        if (n.isPassword()) return t == null ? "" : "(password field)";
        return t == null ? "" : t.toString().trim();
    }

    private static String childText(AccessibilityNodeInfo n) {
        StringBuilder sb = new StringBuilder();
        collect(n, sb, 0);
        return sb.toString().trim();
    }

    private static void collect(AccessibilityNodeInfo n, StringBuilder sb, int depth) {
        if (n == null || depth > 6 || sb.length() > MAX_LABEL) return;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c == null || !c.isVisibleToUser()) continue;
            String t = ownText(c);
            if (!t.isEmpty()) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(t);
            }
            collect(c, sb, depth + 1);
        }
    }

    private static String clip(String s) {
        return s.length() <= MAX_LABEL ? s : s.substring(0, MAX_LABEL - 1) + "…";
    }

    private static String role(AccessibilityNodeInfo n) {
        String c = n.getClassName() == null ? "" : n.getClassName().toString();
        String simple = c.substring(c.lastIndexOf('.') + 1);
        if (n.isEditable() || simple.contains("EditText")) return "field";
        if (simple.contains("Switch") || simple.contains("Toggle")) return "switch";
        if (simple.contains("CheckBox")) return "checkbox";
        if (simple.contains("RadioButton")) return "radio";
        if (simple.contains("Button")) return "button";
        if (n.isScrollable() || simple.contains("RecyclerView") || simple.contains("ListView")
                || simple.contains("ScrollView")) return "list";
        if (simple.contains("Image")) return n.isClickable() ? "button" : "image";
        if (n.isClickable()) return "item";
        return "text";
    }

    private static String flags(AccessibilityNodeInfo n) {
        StringBuilder f = new StringBuilder();
        if (n.isClickable()) add(f, "click");
        if (n.isEditable()) add(f, "edit");
        if (n.isScrollable()) add(f, "scroll");
        if (n.isCheckable()) add(f, n.isChecked() ? "on" : "off");
        if (n.isSelected()) add(f, "selected");
        if (n.isFocused()) add(f, "focused");
        if (!n.isEnabled()) add(f, "disabled");
        return f.toString();
    }

    private static void add(StringBuilder f, String s) {
        if (f.length() > 0) f.append(',');
        f.append(s);
    }
}
