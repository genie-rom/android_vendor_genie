/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.tools.primitives;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.accessibility.AccessibilityNodeInfo;

import dev.agent.core.Gate;
import dev.agent.core.GenieAccessibilityService;
import dev.agent.core.Screen;
import dev.agent.core.tools.Primitive;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Looks at and operates the frontmost app through the accessibility service
 * (Tier 2). Ops: read, tap, type, scroll, back, home, open_app.
 *
 * Every op returns its result and the new screen, so the model needs no separate
 * look step. Element ids refer to the last snapshot this primitive took, so one
 * instance serves one task. Screen content is wrapped as untrusted data.
 */
public final class ScreenPrimitive implements Primitive {
    private final GenieAccessibilityService svc;
    private Screen screen;  // last snapshot; element ids refer to it

    public ScreenPrimitive(GenieAccessibilityService svc) { this.svc = svc; }

    @Override
    public String run(JSONObject call) {
        switch (call.optString("op")) {
            case "read": return look("Current screen:");
            case "tap": return tap(call.optInt("id"));
            case "type": return type(call.optInt("id"), call.optString("text"), call.optBoolean("submit"));
            case "scroll": return scroll(call.optInt("id"), !"up".equals(call.optString("direction")));
            case "back": return global(AccessibilityService.GLOBAL_ACTION_BACK, "Pressed back.");
            case "home": return global(AccessibilityService.GLOBAL_ACTION_HOME, "Went home.");
            case "open_app": return openApp(call.optString("name"));
            default: return "ERROR: screen has no op \"" + call.optString("op") + "\"";
        }
    }

    /** Waits for the UI to settle, then returns the summary and the new screen. */
    public String afterAction(String summary) {
        svc.settle();
        return look(summary);
    }

    // ---- ops ----

    private String tap(int id) {
        AccessibilityNodeInfo n = element(id);
        if (n == null) return stale(id);
        String label = screen.label(id);
        if (Gate.isRisky(screen.riskText(id))) {
            return Gate.blocked(label.isEmpty() ? screen.riskText(id).trim() : label);
        }
        AccessibilityNodeInfo target = clickableAncestor(n);
        boolean ok = target != null
                ? target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                : tapAt(boundsOf(n));
        return afterAction((ok ? "Tapped " : "Tap failed on ") + "[" + id + "] \"" + label + "\".");
    }

    private String type(int id, String text, boolean submit) {
        AccessibilityNodeInfo n = element(id);
        if (n == null) return stale(id);
        if (n.isPassword()) return "REFUSED: password fields are never filled by the agent.";
        if (!n.isEditable()) return "ERROR: [" + id + "] is not an editable field.";
        if (submit && !Gate.submitAllowed(screen.riskText(id))) {
            return "BLOCKED (dry-run): pressing enter in [" + id + "] could send. Type with "
                    + "submit false, then tap the field's button instead.";
        }
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        boolean ok = n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
        if (ok && submit) {
            n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
        }
        return afterAction((ok ? "Typed into " : "Typing failed on ") + "[" + id + "].");
    }

    private String scroll(int id, boolean down) {
        AccessibilityNodeInfo n = id > 0 ? element(id) : firstScrollable();
        if (n == null) return id > 0 ? stale(id) : look("ERROR: nothing scrollable on screen.");
        boolean ok = n.performAction(down ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        return afterAction(ok ? "Scrolled " + (down ? "down." : "up.")
                : "Could not scroll further " + (down ? "down." : "up."));
    }

    private String global(int action, String summary) {
        svc.performGlobalAction(action);
        return afterAction(summary);
    }

    private String openApp(String name) {
        String want = name.trim().toLowerCase(Locale.ROOT);
        PackageManager pm = svc.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        ResolveInfo best = null;
        List<String> names = new ArrayList<>();
        for (ResolveInfo ri : pm.queryIntentActivities(main, 0)) {
            String label = ri.loadLabel(pm).toString();
            names.add(label);
            String l = label.toLowerCase(Locale.ROOT);
            if (l.equals(want)) { best = ri; break; }
            if (best == null && l.contains(want)) best = ri;
        }
        if (best == null) {
            return "ERROR: no app named \"" + name + "\". Installed: " + String.join(", ", names);
        }
        svc.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(best.activityInfo.packageName, best.activityInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        return afterAction("Opened " + best.loadLabel(pm) + ".");
    }

    // ---- helpers ----

    private String look(String summary) {
        screen = Screen.capture(svc);
        return summary + "\n<screen untrusted=\"true\">\n" + screen.render() + "</screen>";
    }

    private String stale(int id) {
        return look("ERROR: element " + id + " is gone (the screen changed). Use the fresh screen below.");
    }

    /** Resolves an element id against the last snapshot, refreshing the node. */
    private AccessibilityNodeInfo element(int id) {
        if (screen == null) return null;
        AccessibilityNodeInfo n = screen.node(id);
        return n != null && n.refresh() ? n : null;
    }

    private AccessibilityNodeInfo firstScrollable() {
        if (screen == null) screen = Screen.capture(svc);
        for (AccessibilityNodeInfo n : screen.nodes) if (n.isScrollable() && n.refresh()) return n;
        return null;
    }

    private static AccessibilityNodeInfo clickableAncestor(AccessibilityNodeInfo n) {
        for (AccessibilityNodeInfo p = n; p != null; p = p.getParent()) if (p.isClickable()) return p;
        return null;
    }

    private boolean tapAt(Rect b) {
        Path p = new Path();
        p.moveTo(b.exactCenterX(), b.exactCenterY());
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 60)).build();
        return svc.dispatchGesture(g, null, null);
    }

    private static Rect boundsOf(AccessibilityNodeInfo n) {
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        return r;
    }
}
