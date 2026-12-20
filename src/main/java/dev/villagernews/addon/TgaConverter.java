package dev.villagernews.addon;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

/** Decodes the truecolor TGA files Bedrock packs use (raw or RLE, 24/32 bit) into PNG. */
final class TgaConverter {
    private TgaConverter() {}

    static byte[] toPng(byte[] d) throws IOException {
        int idLength = d[0] & 0xFF;
        int colorMapType = d[1] & 0xFF;
        int type = d[2] & 0xFF;
        int cmapLength = u16(d, 5);
        int cmapDepth = d[7] & 0xFF;
        int width = u16(d, 12);
        int height = u16(d, 14);
        int bpp = d[16] & 0xFF;
        int descriptor = d[17] & 0xFF;
        if (colorMapType != 0 || (type != 2 && type != 10 && type != 3 && type != 11)) {
            throw new IOException("unsupported TGA type " + type);
        }
        int bytes = bpp / 8;
        int pos = 18 + idLength + (colorMapType == 1 ? cmapLength * (cmapDepth / 8) : 0);
        int[] argb = new int[width * height];
        boolean rle = type == 10 || type == 11;
        int i = 0;
        while (i < argb.length) {
            if (rle) {
                int header = d[pos++] & 0xFF;
                int count = (header & 0x7F) + 1;
                if ((header & 0x80) != 0) {
                    int px = pixel(d, pos, bytes);
                    pos += bytes;
                    for (int k = 0; k < count && i < argb.length; k++) argb[i++] = px;
                } else {
                    for (int k = 0; k < count && i < argb.length; k++) {
                        argb[i++] = pixel(d, pos, bytes);
                        pos += bytes;
                    }
                }
            } else {
                argb[i++] = pixel(d, pos, bytes);
                pos += bytes;
            }
        }
        boolean topDown = (descriptor & 0x20) != 0;
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            int srcRow = topDown ? y : height - 1 - y;
            img.setRGB(0, y, width, 1, argb, srcRow * width, width);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static int pixel(byte[] d, int p, int bytes) {
        if (bytes == 1) {
            int g = d[p] & 0xFF;
            return 0xFF000000 | g << 16 | g << 8 | g;
        }
        int b = d[p] & 0xFF;
        int g = d[p + 1] & 0xFF;
        int r = d[p + 2] & 0xFF;
        int a = bytes == 4 ? d[p + 3] & 0xFF : 0xFF;
        return a << 24 | r << 16 | g << 8 | b;
    }

    private static int u16(byte[] d, int p) {
        return (d[p] & 0xFF) | (d[p + 1] & 0xFF) << 8;
    }
}
