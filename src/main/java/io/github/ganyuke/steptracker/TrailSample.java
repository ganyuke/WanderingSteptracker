package io.github.ganyuke.steptracker;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

record TrailSample(String dimension, int x, int y, int z, boolean startsSegment) {
    static final String CHANNEL = "wanderingsteptracker:trail_v2";

    byte[] encode(boolean afterGap) {
        byte[] key = dimension.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(1 + 3 * Integer.BYTES + key.length)
                .put((byte) (startsSegment || afterGap ? 1 : 0))
                .putInt(x)
                .putInt(y)
                .putInt(z)
                .put(key)
                .array();
    }
}
