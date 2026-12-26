package com.studiobing.retake;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import javax.imageio.ImageIO;

/** Makes a save's picture small enough to be sent, on a server. What a game uses for that isn't there. */
final class Pictures {
    /** Wide enough for the menu. */
    static final int WIDE_ENOUGH = 480;
    /** With room to spare for whatever else is in the same message. */
    static final int MOST_BYTES = 700_000;

    private static final int LARGEST_SIDE = 4096;
    private static final long PNG = 0x89504E470D0A1A0AL;

    /** Whether this is a picture that can be looked at. A small file can say that it's a huge one, and there's not enough memory for that. */
    static boolean fine(byte[] png) {
        if (png.length < 24) return false;
        ByteBuffer start = ByteBuffer.wrap(png);
        int width = start.getInt(16), height = start.getInt(20);
        return start.getLong(0) == PNG && width > 0 && height > 0 && width <= LARGEST_SIDE && height <= LARGEST_SIDE;
    }

    /** Returns the picture as a file no bigger than that, or nothing. A game has mostly made it small enough already. */
    static byte[] small(byte[] png) {
        if (png.length <= MOST_BYTES) return png;
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
            if (image == null) return new byte[0];
            int width = Math.min(WIDE_ENOUGH, image.getWidth()), height = Math.max(1, image.getHeight() * width / image.getWidth());
            BufferedImage small = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            Graphics2D draw = small.createGraphics();
            draw.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            draw.drawImage(image, 0, 0, width, height, null);
            draw.dispose();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(small, "png", out);
            return out.size() <= MOST_BYTES ? out.toByteArray() : new byte[0];
        } catch (IOException | RuntimeException | LinkageError e) {
            // Some servers run on a Java that can't draw.
            Retake.LOG.warn("Couldn't make a picture smaller", e);
            return new byte[0];
        }
    }

    private Pictures() {
    }
}
