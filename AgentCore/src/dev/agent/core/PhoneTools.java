package dev.agent.core;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Path;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The M4 tool set: look and touch through accessibility, plus shortcuts.
 * Every action returns its result and the new screen, so the model needs no
 * separate look step. Screen content is marked as untrusted data.
 */
final class PhoneTools {
    private final Context context;
    private final GenieAccessibilityService svc;
    private final Map<String, Tool> tools = new LinkedHashMap<>();
    private Screen screen;  // last snapshot; element ids refer to it

    PhoneTools(Context context, GenieAccessibilityService svc) throws JSONException {
        this.context = context;
        this.svc = svc;
        register();
    }

    JSONArray definitions() throws JSONException {
        JSONArray a = new JSONArray();
        for (Tool t : tools.values()) a.put(t.definition());
        return a;
    }

    String run(String name, JSONObject args) {
        Tool t = tools.get(name);
        if (t == null) return "ERROR: unknown tool " + name;
        try {
            return t.run(args);
        } catch (Exception e) {
            return "ERROR: " + name + " failed: " + e.getMessage();
        }
    }

    // ---- helpers ----

    private String look(String summary) {
        screen = Screen.capture(svc);
        return summary + "\n<screen untrusted=\"true\">\n" + screen.render() + "</screen>";
    }

    private String afterAction(String summary) {
        svc.settle();
        return look(summary);
    }

    /** Resolves an element id against the last snapshot, refreshing the node. */
    private AccessibilityNodeInfo element(int id) {
        if (screen == null) return null;
        AccessibilityNodeInfo n = screen.node(id);
        return n != null && n.refresh() ? n : null;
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

    private String stale(int id) {
        return look("ERROR: element " + id + " is gone (the screen changed). Use the fresh screen below.");
    }

    // ---- tools ----

    private void register() throws JSONException {
        add(new Tool("read_screen",
                "Read the current screen of the frontmost app as numbered elements. Use it to see "
                + "where you are. Element ids are valid until the screen changes.",
                Tool.schema()) {
            @Override String run(JSONObject a) { return look("Current screen:"); }
        });

        add(new Tool("tap",
                "Tap a screen element by its id from the latest screen.",
                Tool.schema("id", "integer", "Element id from the latest screen")) {
            @Override String run(JSONObject a) {
                int id = a.optInt("id");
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
        });

        add(new Tool("type",
                "Replace the text in an editable field. Set submit to true to press the keyboard's "
                + "enter/search key afterwards.",
                Tool.schema("id", "integer", "Id of an editable field from the latest screen",
                        "text", "string", "Text to put in the field",
                        "submit", "boolean", "Press enter/search after typing")) {
            @Override String run(JSONObject a) {
                int id = a.optInt("id");
                AccessibilityNodeInfo n = element(id);
                if (n == null) return stale(id);
                if (n.isPassword()) return "REFUSED: password fields are never filled by the agent.";
                if (!n.isEditable()) return "ERROR: [" + id + "] is not an editable field.";
                boolean submit = a.optBoolean("submit");
                if (submit && !Gate.submitAllowed(screen.riskText(id))) {
                    return "BLOCKED (dry-run): pressing enter in [" + id + "] could send. Type with "
                            + "submit false, then tap the field's button instead.";
                }
                n.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                Bundle b = new Bundle();
                b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        a.optString("text"));
                boolean ok = n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
                if (ok && submit) {
                    n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
                }
                return afterAction((ok ? "Typed into " : "Typing failed on ") + "[" + id + "].");
            }
        });

        add(new Tool("scroll",
                "Scroll a list. Use id 0 to scroll the main list on screen.",
                Tool.enumProp(Tool.schema("id", "integer", "Id of a scrollable element, or 0",
                        "direction", "string", "down shows more below, up goes back"),
                        "direction", "down", "up")) {
            @Override String run(JSONObject a) {
                int id = a.optInt("id");
                boolean down = !"up".equals(a.optString("direction"));
                AccessibilityNodeInfo n = id > 0 ? element(id) : firstScrollable();
                if (n == null) return id > 0 ? stale(id) : look("ERROR: nothing scrollable on screen.");
                boolean ok = n.performAction(down ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                        : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
                return afterAction(ok ? "Scrolled " + (down ? "down." : "up.")
                        : "Could not scroll further " + (down ? "down." : "up."));
            }
        });

        add(new Tool("back", "Press the system back button.", Tool.schema()) {
            @Override String run(JSONObject a) {
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
                return afterAction("Pressed back.");
            }
        });

        add(new Tool("home", "Go to the home screen.", Tool.schema()) {
            @Override String run(JSONObject a) {
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
                return afterAction("Went home.");
            }
        });

        add(new Tool("open_app",
                "Open an installed app by name (for example Settings, Clock, Contacts, Messages, Browser).",
                Tool.schema("name", "string", "App name as shown in the launcher")) {
            @Override String run(JSONObject a) {
                String want = a.optString("name").trim().toLowerCase(Locale.ROOT);
                PackageManager pm = context.getPackageManager();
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
                if (best == null) return "ERROR: no app named \"" + a.optString("name")
                        + "\". Installed: " + String.join(", ", names);
                Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                        .setClassName(best.activityInfo.packageName, best.activityInfo.name)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                context.startActivity(i);
                return afterAction("Opened " + best.loadLabel(pm) + ".");
            }
        });

        add(new Tool(Tools.YOUTUBE_SEARCH,
                "Open YouTube search results for a query. Prefer this over operating the YouTube UI.",
                Tool.schema("query", "string", "What to search for, in the user's words")) {
            @Override String run(JSONObject a) {
                String q = a.optString("query").trim();
                Intent i = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q)))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(i);
                } catch (ActivityNotFoundException e) {
                    return "ERROR: nothing can open YouTube links.";
                }
                return afterAction("Opened YouTube search for \"" + q + "\".");
            }
        });

        add(new Tool(Torch.NAME, Torch.DESCRIPTION, Torch.schema()) {
            @Override String run(JSONObject a) { return Torch.set(context, a.optBoolean("on")); }
        });
    }

    private void add(Tool t) { tools.put(t.name, t); }

    private AccessibilityNodeInfo firstScrollable() {
        if (screen == null) screen = Screen.capture(svc);
        for (AccessibilityNodeInfo n : screen.nodes) if (n.isScrollable() && n.refresh()) return n;
        return null;
    }

    private static Rect boundsOf(AccessibilityNodeInfo n) {
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        return r;
    }
}
