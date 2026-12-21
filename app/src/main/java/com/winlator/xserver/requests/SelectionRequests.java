package com.winlator.xserver.requests;

import static com.winlator.xserver.XClientRequestHandler.RESPONSE_CODE_SUCCESS;

import com.winlator.xconnector.XInputStream;
import com.winlator.xconnector.XOutputStream;
import com.winlator.xconnector.XStreamLock;
import com.winlator.xserver.Atom;
import com.winlator.xserver.Property;
import com.winlator.xserver.Window;
import com.winlator.xserver.XClient;
import com.winlator.xserver.events.Event;
import com.winlator.xserver.errors.BadAtom;
import com.winlator.xserver.errors.BadWindow;
import com.winlator.xserver.errors.XRequestError;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public abstract class SelectionRequests {
    public static final byte CONVERT_SELECTION = 24;

    public static void setSelectionOwner(XClient client, XInputStream inputStream, XOutputStream outputStream) throws IOException, XRequestError {
        int windowId = inputStream.readInt();
        int atom = inputStream.readInt();
        int timestamp = inputStream.readInt();

        Window owner = client.xServer.windowManager.getWindow(windowId);
        if (owner == null) throw new BadWindow(windowId);
        if (!Atom.isValid(atom)) throw new BadAtom(atom);

        client.xServer.selectionManager.setSelection(atom, owner, client, timestamp);
    }

    public static void getSelectionOwner(XClient client, XInputStream inputStream, XOutputStream outputStream) throws IOException, XRequestError {
        int atom = inputStream.readInt();
        if (!Atom.isValid(atom)) throw new BadAtom(atom);
        Window owner = client.xServer.selectionManager.getSelection(atom).owner;

        try (XStreamLock lock = outputStream.lock()) {
            outputStream.writeByte(RESPONSE_CODE_SUCCESS);
            outputStream.writeByte((byte)0);
            outputStream.writeShort(client.getSequenceNumber());
            outputStream.writeInt(0);
            outputStream.writeInt(owner != null ? owner.id : 0);
            outputStream.writePad(20);
        }
    }

    public static void convertSelection(XClient client, XInputStream inputStream) throws XRequestError {
        int requestorId = inputStream.readInt();
        int selection = inputStream.readInt();
        int target = inputStream.readInt();
        int requestedProperty = inputStream.readInt();
        int timestamp = inputStream.readInt();
        Window requestor = client.xServer.windowManager.getWindow(requestorId);
        if (requestor == null) throw new BadWindow(requestorId);

        int notifyProperty = 0;
        byte[] clipboard = client.xServer.selectionManager.getClipboardData(selection);
        int utf8Atom = client.xServer.selectionManager.getUtf8StringAtom();
        int targetsAtom = client.xServer.selectionManager.getTargetsAtom();
        int property = requestedProperty != 0 ? requestedProperty : target;
        if (clipboard != null && (target == utf8Atom || target == targetsAtom)) {
            byte[] propertyData;
            int type;
            Property.Format format;
            if (target == utf8Atom) {
                propertyData = clipboard;
                type = utf8Atom;
                format = Property.Format.BYTE_ARRAY;
            } else {
                ByteBuffer targets = ByteBuffer.allocate(8).order(client.getOutputStream().buffer.order());
                targets.putInt(targetsAtom).putInt(utf8Atom);
                propertyData = targets.array();
                type = Atom.internAtom("ATOM");
                format = Property.Format.INT_ARRAY;
            }
            if (requestor.getProperty(property) != null) requestor.removeProperty(property);
            requestor.modifyProperty(property, type, format, Property.Mode.REPLACE, propertyData);
            notifyProperty = property;
            client.xServer.selectionManager.onClipboardConversion(
                    selection, target, requestorId, notifyProperty, propertyData);
        }
        client.sendEvent(new SelectionNotify(timestamp, requestorId, selection, target, notifyProperty));
    }

    private static final class SelectionNotify extends Event {
        private final int timestamp;
        private final int requestor;
        private final int selection;
        private final int target;
        private final int property;

        SelectionNotify(int timestamp, int requestor, int selection, int target, int property) {
            super(31);
            this.timestamp = timestamp;
            this.requestor = requestor;
            this.selection = selection;
            this.target = target;
            this.property = property;
        }

        @Override
        public void send(short sequenceNumber, XOutputStream outputStream) throws IOException {
            outputStream.writeByte(code);
            outputStream.writeByte((byte)0);
            outputStream.writeShort(sequenceNumber);
            outputStream.writeInt(timestamp);
            outputStream.writeInt(requestor);
            outputStream.writeInt(selection);
            outputStream.writeInt(target);
            outputStream.writeInt(property);
            outputStream.writePad(8);
        }
    }
}
