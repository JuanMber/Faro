package dev.juanmber.faro;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

final class SessionQr {
    static final int WIDTH = 840;

    static int[] pixels(String url) throws WriterException {
        BitMatrix matrix = new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, WIDTH, WIDTH);
        int[] pixels = new int[WIDTH * WIDTH];
        for (int y = 0; y < WIDTH; y++) {
            for (int x = 0; x < WIDTH; x++)
                pixels[y * WIDTH + x] = matrix.get(x, y) ? 0xff09272d : 0xffffffff;
        }
        return pixels;
    }
}
