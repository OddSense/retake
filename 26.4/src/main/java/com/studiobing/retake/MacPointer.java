package com.studiobing.retake;

import org.jspecify.annotations.Nullable;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.macosx.ObjCRuntime;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;

/** Asks macOS for the pictures of its own cursors. */
final class MacPointer {
    /** {@code width}, {@code height} and the spot that clicks are in points, which is what the mouse is measured in. */
    record Picture(byte[] png, double width, double height, double hotX, double hotY) {
    }

    private static final int PNG = 4;
    private static final long SEND = ObjCRuntime.getLibrary().getFunctionAddress("objc_msgSend");
    private static final long CLASS_METHOD = ObjCRuntime.getLibrary().getFunctionAddress("class_getClassMethod");
    private static final long PUSH = ObjCRuntime.getLibrary().getFunctionAddress("objc_autoreleasePoolPush");
    private static final long POP = ObjCRuntime.getLibrary().getFunctionAddress("objc_autoreleasePoolPop");

    /**
     * Render thread, which on a Mac is the one that may ask.
     *
     * @param scale how many pixels a point is wide
     * @param names what the cursor is called, first the one the game would get. Not every macOS has all of them.
     */
    static @Nullable Picture read(double scale, String... names) {
        long pool = JNI.invokeP(PUSH);
        try {
            long cursors = ObjCRuntime.objc_getClass("NSCursor");
            for (String name : names) {
                // Asking for one that isn't there would close the game.
                if (JNI.invokePPP(cursors, selector(name), CLASS_METHOD) == 0) continue;
                long cursor = send(cursors, name);
                Picture picture = cursor == 0 ? null : read(cursor, scale);
                if (picture != null) return picture;
            }
            return null;
        } finally {
            JNI.invokePV(pool, POP);
        }
    }

    private static @Nullable Picture read(long cursor, double scale) {
        long image = send(cursor, "image");
        double[] size = pair(image, "size"), hot = pair(cursor, "hotSpot");
        // The same picture in a few sizes. The smallest one that has enough pixels is the one macOS takes too.
        long sizes = send(image, "representations"), count = send(sizes, "count");
        long best = 0, bestWidth = 0, bitmaps = ObjCRuntime.objc_getClass("NSBitmapImageRep");
        for (long i = 0; i < count; i++) {
            long one = JNI.invokePPPP(sizes, selector("objectAtIndex:"), i, SEND);
            if ((JNI.invokePPPP(one, selector("isKindOfClass:"), bitmaps, SEND) & 0xFF) == 0) continue;
            long width = send(one, "pixelsWide");
            boolean enough = width >= size[0] * scale - 0.5, hadEnough = bestWidth >= size[0] * scale - 0.5;
            if (best == 0 || (enough ? !hadEnough || width < bestWidth : !hadEnough && width > bestWidth)) {
                best = one;
                bestWidth = width;
            }
        }
        if (best == 0) return null;
        long nothing = send(ObjCRuntime.objc_getClass("NSDictionary"), "dictionary");
        long data = JNI.invokePPPPP(best, selector("representationUsingType:properties:"), PNG, nothing, SEND);
        if (data == 0) return null;
        ByteBuffer bytes = MemoryUtil.memByteBuffer(send(data, "bytes"), (int) send(data, "length"));
        byte[] png = new byte[bytes.remaining()];
        bytes.get(png);
        return new Picture(png, size[0], size[1], hot[0], hot[1]);
    }

    /** Two numbers that belong together, like a size. Asked for by name they come in a box, or Java couldn't take them. */
    private static double[] pair(long object, String name) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long key = JNI.invokePPPP(ObjCRuntime.objc_getClass("NSString"), selector("stringWithUTF8String:"),
                    MemoryUtil.memAddress(stack.ASCII(name)), SEND);
            long box = JNI.invokePPPP(object, selector("valueForKey:"), key, SEND);
            DoubleBuffer two = stack.callocDouble(2);
            JNI.invokePPPV(box, selector("getValue:"), MemoryUtil.memAddress(two), SEND);
            return new double[]{two.get(0), two.get(1)};
        }
    }

    private static long send(long object, String name) {
        return JNI.invokePPP(object, selector(name), SEND);
    }

    private static long selector(String name) {
        return ObjCRuntime.sel_registerName(name);
    }

    private MacPointer() {
    }
}
