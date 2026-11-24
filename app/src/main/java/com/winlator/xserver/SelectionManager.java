package com.winlator.xserver;

import android.os.SystemClock;
import android.util.SparseArray;

import com.winlator.xserver.events.SelectionClear;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.Consumer;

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
    private long incomingGeneration;
    private Consumer<String> incomingCallback;
    private final int incomingProperty;
    private int incomingTarget;
    private int incomingTimestamp;
    private int lastIncomingTimestamp;
    private Window incomingOwner;
    private XClient incomingOwnerClient;

    public SelectionManager(WindowManager windowManager) {
        rootWindow = windowManager.rootWindow;
        clipboardAtom = Atom.internAtom("CLIPBOARD");
        utf8StringAtom = Atom.internAtom("UTF8_STRING");
        targetsAtom = Atom.internAtom("TARGETS");
        incomingProperty = Atom.internAtom("WFBRIDGE_ACK");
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

    public long requestIncomingClipboardText(Consumer<String> callback) {
        XClient ownerClient;
        IncomingSelectionRequest request;
        long token;
        synchronized (this) {
            token = ++incomingGeneration;
            incomingTarget = utf8StringAtom;
            rootWindow.removeProperty(incomingProperty);
            incomingCallback = callback;
            // SelectionRequest.time is a wrapping X timestamp, not wall-clock time or CurrentTime.
            int timestamp = (int)SystemClock.uptimeMillis();
            if (timestamp == 0 || timestamp == lastIncomingTimestamp) {
                timestamp = lastIncomingTimestamp + 1;
                if (timestamp == 0) timestamp = 1;
            }
            incomingTimestamp = lastIncomingTimestamp = timestamp;
            Selection selection = getSelection(clipboardAtom);
            incomingOwner = selection.owner;
            incomingOwnerClient = selection.client;
            if (selection.owner == null || selection.owner == rootWindow || selection.client == null) {
                incomingCallback = null;
                ownerClient = null;
                request = null;
            } else {
                ownerClient = selection.client;
                request = new IncomingSelectionRequest(selection.owner.id, rootWindow.id, clipboardAtom,
                        utf8StringAtom, incomingProperty, incomingTimestamp);
            }
        }
        if (ownerClient == null) callback.accept(null);
        else ownerClient.sendEvent(request);
        return token;
    }

    public synchronized void cancelIncomingClipboardText(long token) {
        if (token == incomingGeneration) {
            incomingCallback = null;
            if (incomingProperty != 0) rootWindow.removeProperty(incomingProperty);
        }
    }

    public void onIncomingSelectionNotify(XClient sender, byte[] event) {
        Consumer<String> callback = null;
        String value = null;
        IncomingSelectionRequest retry = null;
        synchronized (this) {
            if (event.length < 32 || (event[0] & 0x7f) != 31) return;
            java.nio.ByteBuffer fields = java.nio.ByteBuffer.wrap(event).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            int requestor = fields.getInt(8), selection = fields.getInt(12), target = fields.getInt(16), property = fields.getInt(20);
            if (requestor != rootWindow.id || selection != clipboardAtom || target != incomingTarget) return;
            if (incomingCallback == null || (property != 0 && property != incomingProperty) ||
                    fields.getInt(4) != incomingTimestamp) return;
            Selection current = getSelection(clipboardAtom);
            if (sender != incomingOwnerClient || current.client != sender || current.owner != incomingOwner) return;
            if (property == 0 && target == utf8StringAtom) {
                incomingTarget = Atom.internAtom("STRING");
                retry = new IncomingSelectionRequest(incomingOwner.id, rootWindow.id, clipboardAtom,
                        incomingTarget, incomingProperty, incomingTimestamp);
                rootWindow.removeProperty(incomingProperty);
            } else if (property != 0) {
                Property response = rootWindow.getProperty(property);
                if (response == null || response.type != target || response.format != Property.Format.BYTE_ARRAY) return;
                value = new String(response.data.array(), target == utf8StringAtom
                        ? StandardCharsets.UTF_8 : StandardCharsets.ISO_8859_1);
                callback = incomingCallback;
                incomingCallback = null;
            } else {
                callback = incomingCallback;
                incomingCallback = null;
            }
            if (retry == null) {
                if (property != 0) rootWindow.removeProperty(property);
            }
        }
        if (retry != null) sender.sendEvent(retry);
        if (callback != null) callback.accept(value);
    }

    private static final class IncomingSelectionRequest extends com.winlator.xserver.events.Event {
        private final int owner, requestor, selection, target, property, timestamp;
        IncomingSelectionRequest(int owner, int requestor, int selection, int target, int property, int timestamp) {
            super(30); this.owner = owner; this.requestor = requestor; this.selection = selection; this.target = target; this.property = property;
            this.timestamp = timestamp;
        }
        @Override public void send(short sequence, com.winlator.xconnector.XOutputStream output) throws java.io.IOException {
            output.writeByte(code); output.writeByte((byte)0); output.writeShort(sequence); output.writeInt(timestamp);
            output.writeInt(owner); output.writeInt(requestor); output.writeInt(selection); output.writeInt(target); output.writeInt(property); output.writeInt(0);
        }
    }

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

    public synchronized void releaseClipboardData(long expectedGeneration) {
        if (expectedGeneration != clipboardGeneration || getSelection(clipboardAtom).owner != rootWindow) return;
        cancelClipboardReadCallbacks(expectedGeneration);
        clipboardData = null;
        setSelection(clipboardAtom, null, null, 0);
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
        if (atom == clipboardAtom && (selection.owner != owner || selection.client != client)) {
            incomingGeneration++;
            incomingCallback = null;
            if (incomingProperty != 0) rootWindow.removeProperty(incomingProperty);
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
            int atom = selections.keyAt(i);
            Selection selection = selections.valueAt(i);
            if (selection.owner == resource) {
                selection.owner = null;
                selection.client = null;
                if (resource == rootWindow) clipboardData = null;
                if (atom == clipboardAtom) {
                    incomingGeneration++;
                    incomingCallback = null;
                    if (incomingProperty != 0) rootWindow.removeProperty(incomingProperty);
                }
            }
        }
    }
}
