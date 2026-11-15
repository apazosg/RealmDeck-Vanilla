package com.winlator.xserver;

import android.util.SparseArray;

import com.winlator.xserver.events.SelectionClear;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public class SelectionManager implements XResourceManager.OnResourceLifecycleListener {
    private final SparseArray<Selection> selections = new SparseArray<>();
    private final Window rootWindow;
    private final int clipboardAtom;
    private final int utf8StringAtom;
    private final int targetsAtom;
    private byte[] clipboardData;
    private Runnable clipboardTargetsReadCallback;
    private Runnable clipboardReadCallback;
    private long clipboardGeneration;
    private long pendingReadGeneration = -1;
    private int pendingReadRequestor;
    private int pendingReadProperty;
    private int pendingReadKind;
    private byte[] pendingReadExpectedData;

    public SelectionManager(WindowManager windowManager) {
        rootWindow = windowManager.rootWindow;
        clipboardAtom = Atom.internAtom("CLIPBOARD");
        utf8StringAtom = Atom.internAtom("UTF8_STRING");
        targetsAtom = Atom.internAtom("TARGETS");
        windowManager.addOnResourceLifecycleListener(this);
    }

    public synchronized long setClipboardData(String text, Runnable onTargetsRead, Runnable onRead) {
        clipboardData = text.getBytes(StandardCharsets.UTF_8);
        clipboardTargetsReadCallback = onTargetsRead;
        clipboardReadCallback = onRead;
        clipboardGeneration++;
        pendingReadGeneration = -1;
        pendingReadKind = 0;
        pendingReadExpectedData = null;
        setSelection(clipboardAtom, rootWindow, null, 0);
        return clipboardGeneration;
    }

    public synchronized byte[] getClipboardData(int selection) {
        return selection == clipboardAtom && getSelection(selection).owner == rootWindow && clipboardData != null
                ? clipboardData.clone() : null;
    }

    public int getClipboardAtom() { return clipboardAtom; }
    public int getUtf8StringAtom() { return utf8StringAtom; }
    public int getTargetsAtom() { return targetsAtom; }

    public synchronized void onClipboardConversion(int selection, int target, int requestor, int property,
            byte[] propertyData) {
        if (selection != clipboardAtom || property == 0 || clipboardData == null ||
                getSelection(selection).owner != rootWindow) return;
        if (target == targetsAtom && clipboardTargetsReadCallback != null) {
            pendingReadGeneration = clipboardGeneration;
            pendingReadRequestor = requestor;
            pendingReadProperty = property;
            pendingReadKind = 1;
            pendingReadExpectedData = propertyData.clone();
        } else if (target == utf8StringAtom && clipboardReadCallback != null) {
            pendingReadGeneration = clipboardGeneration;
            pendingReadRequestor = requestor;
            pendingReadProperty = property;
            pendingReadKind = 2;
            pendingReadExpectedData = propertyData.clone();
        }
    }

    public synchronized long getClipboardPropertyReadToken(int requestor, int property, int type,
            int longOffset, long longLength, Property propertyValue) {
        if (pendingReadGeneration != clipboardGeneration || pendingReadRequestor != requestor ||
                pendingReadProperty != property || clipboardData == null || propertyValue == null ||
                longOffset != 0 || pendingReadExpectedData == null ||
                !Arrays.equals(pendingReadExpectedData, propertyValue.data.array())) return -1;
        if (pendingReadKind == 1) {
            int atomType = Atom.internAtom("ATOM");
            if ((type != 0 && type != atomType) || propertyValue.type != atomType ||
                    propertyValue.format != Property.Format.INT_ARRAY || propertyValue.data.capacity() != 8 ||
                    longLength < 2) return -1;
        } else if (pendingReadKind == 2) {
            if ((type != 0 && type != utf8StringAtom) ||
                    longLength < (clipboardData.length + 3L) / 4 || propertyValue.type != utf8StringAtom ||
                    propertyValue.format != Property.Format.BYTE_ARRAY ||
                    !Arrays.equals(clipboardData, propertyValue.data.array())) return -1;
        } else return -1;
        return clipboardGeneration;
    }

    public void completeClipboardPropertyRead(long generation, int requestor, int property) {
        Runnable callback;
        synchronized (this) {
            if (generation < 0 || generation != clipboardGeneration || pendingReadGeneration != generation ||
                    pendingReadRequestor != requestor || pendingReadProperty != property) return;
            if (pendingReadKind == 1) {
                callback = clipboardTargetsReadCallback;
            } else if (pendingReadKind == 2) {
                callback = clipboardReadCallback;
                clipboardReadCallback = null;
                clipboardTargetsReadCallback = null;
            } else return;
            pendingReadGeneration = -1;
            pendingReadKind = 0;
            pendingReadExpectedData = null;
        }
        if (callback != null) callback.run();
    }

    public synchronized void cancelClipboardReadCallbacks(long expectedGeneration) {
        if (expectedGeneration != clipboardGeneration) return;
        clipboardTargetsReadCallback = null;
        clipboardReadCallback = null;
        pendingReadGeneration = -1;
        pendingReadKind = 0;
        pendingReadExpectedData = null;
    }

    public static class Selection {
        public Window owner;
        private XClient client;
    }

    public synchronized void setSelection(int atom, Window owner, XClient client, int timestamp) {
        Selection selection = getSelection(atom);
        if (selection.owner != null && (owner == null || selection.owner != owner || selection.client != client)) {
            if (selection.client != null) selection.client.sendEvent(new SelectionClear(timestamp, selection.owner, atom));
        }
        if (atom == clipboardAtom && owner != rootWindow) {
            clipboardData = null;
            clipboardTargetsReadCallback = null;
            clipboardReadCallback = null;
            pendingReadGeneration = -1;
            pendingReadKind = 0;
            pendingReadExpectedData = null;
        }
        selection.owner = owner;
        selection.client = client;
    }

    public synchronized Selection getSelection(int atom) {
        Selection selection = selections.get(atom);
        if (selection != null) return selection;
        selection = new Selection();
        selections.put(atom, selection);
        return selection;
    }

    @Override
    public synchronized void onFreeResource(XResource resource) {
        for (int i = 0; i < selections.size(); i++) {
            Selection selection = selections.valueAt(i);
            if (selection.owner == resource) {
                selection.owner = null;
                selection.client = null;
                if (resource == rootWindow) clipboardData = null;
            }
        }
    }
}
