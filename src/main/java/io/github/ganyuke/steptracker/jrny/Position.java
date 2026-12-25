package io.github.ganyuke.steptracker.jrny;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

public record Position(int x, int y, int z) {
    boolean packed() {
        return x >= -(1 << 25) && x < (1 << 25)
                && z >= -(1 << 25) && z < (1 << 25)
                && y >= -2048 && y <= 2047;
    }

    void write(DataOutput out) throws IOException {
        if (packed()) {
            out.writeLong(((long) x & 0x3ffffff) << 38
                    | ((long) z & 0x3ffffff) << 12 | (y & 0xfff));
        } else {
            out.writeInt(x);
            out.writeInt(y);
            out.writeInt(z);
        }
    }

    static Position read(DataInput in, boolean extended) throws IOException {
        if (extended) {
            return new Position(in.readInt(), in.readInt(), in.readInt());
        }
        long bits = in.readLong();
        return new Position((int) (bits >> 38), Jrny.signed((int) bits, 12),
                Jrny.signed((int) (bits >>> 12), 26));
    }

    Position advance(int dx, int dy, int dz, int count) {
        return new Position(Math.addExact(x, dx * count), Math.addExact(y, dy * count),
                Math.addExact(z, dz * count));
    }
}
