package com.aritxonly.myhypermodifier;

import android.content.res.Resources;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Protects the Super Island media surface when another module replaces its background view.
 *
 * The island media layout owns exactly one full-bleed background child, {@code media_bg_view},
 * and every island ConstraintSet — the stock one and this module's presets alike — anchors the
 * cover, both headers, the progress row and the action chain to it.  A module that paints its
 * own gradient or blur backdrop detaches that child and installs a substitute, which used to
 * remove both the id this module recognised the surface by and the id its background height was
 * written to.  Surface detection is therefore class-based, and the substitute inherits the
 * expected id again so the loaded ConstraintSet keeps resolving.
 *
 * Only the island media classes are matched: the shade media card also lives in a
 * ConstraintLayout and must never be adopted.
 */
final class IslandSurfaceAdoption {
    private static final String[] ISLAND_CLASS_PREFIXES = {
            "com.android.systemui.statusbar.notification.mediaisland.",
            "miui.systemui.dynamicisland."
    };
    /** Guards against adopting a nested look-alike instead of the real background slot. */
    private static final String CONSTRAINT_PARENT = "ConstraintLayout";

    private static final Map<Resources, Ids> IDS = new WeakHashMap<>();
    private static final Set<View> RENAMED =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private IslandSurfaceAdoption() {
    }

    /** True for the island player and its descendants, false for the shade media card. */
    static boolean isIslandSurface(View view) {
        for (View current = view; current != null; ) {
            String name = current.getClass().getName();
            for (String prefix : ISLAND_CLASS_PREFIXES) {
                if (name.startsWith(prefix)) return true;
            }
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    /**
     * Returns whether {@code root} is an island surface, and restores the expected background id
     * when another module replaced the background slot.  Safe at every apply boundary.
     */
    static boolean adopt(View root) {
        if (root == null || !isIslandSurface(root)) return false;
        Ids ids = ids(root);
        if (ids.backgroundView == 0 || root.findViewById(ids.backgroundView) != null) return true;
        if (ids.background == 0 || ids.background == ids.backgroundView) return true;
        View substitute = root.findViewById(ids.background);
        if (!isBackgroundSlot(substitute)) return true;
        substitute.setId(ids.backgroundView);
        RENAMED.add(root);
        return true;
    }

    /** True once after {@link #adopt(View)} renamed a substitute background for this player. */
    static boolean consumeRenamed(View root) {
        return root != null && RENAMED.remove(root);
    }

    /**
     * Applies the preset height to an adopted background immediately.
     *
     * The substitute was created after the ConstraintSet reached its player, so no constraint has
     * been written into its LayoutParams yet.  Waiting for the next {@code applyTo} would leave
     * the card one media update behind the selected preset.
     */
    static void applyIslandBackgroundHeight(View root) {
        if (root == null) return;
        Ids ids = ids(root);
        View background = ids.backgroundView == 0 ? null : root.findViewById(ids.backgroundView);
        if (background == null) return;
        int height = MediaConstraintCustomizer.requestedMediaIslandHeight(root.getContext());
        if (height <= 0) return;
        ViewGroup.LayoutParams params = background.getLayoutParams();
        if (params == null || params.height == height) return;
        params.height = height;
        background.setLayoutParams(params);
    }

    /**
     * A replacement backdrop is a childless constraint child that fills its parent, which is what
     * both the island background template and the replacement build.  The layout-params type is
     * the reliable signal here: only a constraint child can be the background slot.
     */
    private static boolean isBackgroundSlot(View view) {
        if (view == null) return false;
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params == null) return false;
        boolean fills = (params.width == 0 || params.width == -1)
                && (params.height == 0 || params.height == -1);
        if (!fills || !params.getClass().getName().contains(CONSTRAINT_PARENT)) return false;
        return !(view instanceof ViewGroup group) || group.getChildCount() == 0;
    }

    private static Ids ids(View root) {
        Resources resources = root.getResources();
        String packageName = root.getContext().getPackageName();
        synchronized (IDS) {
            Ids cached = IDS.get(resources);
            if (cached != null && cached.packageName.equals(packageName)) return cached;
            Ids created = new Ids(packageName,
                    MediaConstraintCustomizer.id(root.getContext(), "media_bg"),
                    MediaConstraintCustomizer.id(root.getContext(), "media_bg_view"));
            IDS.put(resources, created);
            return created;
        }
    }

    private record Ids(String packageName, int background, int backgroundView) {}
}
