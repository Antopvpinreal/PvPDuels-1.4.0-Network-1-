package fr.antopvp.duels.wire;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class DuelWire {
    public static final String CHANNEL = "pvpduels:network";
    public static final int NO_RESULT = -2;
    public static final int DRAW = -1;

    public record User(UUID id, String name) {}
    public record Layout(String revision, int held, List<Integer> slots) {}
    public sealed interface Packet permits Request, End, Result, Signal {
        UUID id();
    }
    public record Request(UUID id, User first, User second, String kit, String arena, int rounds,
                          int countdown, int seconds, Layout firstLayout, Layout secondLayout) implements Packet {
        public boolean includes(UUID player) {
            return first.id.equals(player) || second.id.equals(player);
        }
    }
    public record End(UUID id, int outcome, String message) implements Packet {}
    public record Result(Request request, End end) implements Packet {
        @Override
        public UUID id() {
            return request.id;
        }
    }
    public enum SignalKind { STARTED, CANCEL, RESULT_ACK }
    public record Signal(UUID id, SignalKind kind) implements Packet {}

    private DuelWire() {}

    public static byte[] encode(Packet packet) {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            switch (packet) {
                case Request request -> {
                    out.writeByte(1);
                    writeRequest(out, request);
                }
                case End end -> {
                    out.writeByte(2);
                    uuid(out, end.id);
                    writeEnd(out, end);
                }
                case Result result -> {
                    out.writeByte(3);
                    writeRequest(out, result.request);
                    writeEnd(out, result.end);
                }
                case Signal signal -> {
                    out.writeByte(4);
                    uuid(out, signal.id);
                    out.writeByte(signal.kind.ordinal());
                }
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Paquet invalide", e);
        }
        return bytes.toByteArray();
    }

    public static Packet decode(byte[] bytes) throws IOException {
        if (bytes.length > 4096) {
            throw new IOException("Paquet trop long");
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            Packet packet = switch (in.readUnsignedByte()) {
                case 1 -> readRequest(in);
                case 2 -> readEnd(in, uuid(in));
                case 3 -> {
                    Request request = readRequest(in);
                    yield new Result(request, readEnd(in, request.id));
                }
                case 4 -> {
                    UUID id = uuid(in);
                    int kind = in.readUnsignedByte();
                    if (kind >= SignalKind.values().length) {
                        throw new IOException("Signal inconnu");
                    }
                    yield new Signal(id, SignalKind.values()[kind]);
                }
                default -> throw new IOException("Paquet inconnu");
            };
            if (in.available() != 0) {
                throw new IOException("Données supplémentaires");
            }
            return packet;
        }
    }

    private static void writeRequest(DataOutputStream out, Request r) throws IOException {
        uuid(out, r.id);
        uuid(out, r.first.id);
        out.writeUTF(r.first.name);
        uuid(out, r.second.id);
        out.writeUTF(r.second.name);
        out.writeUTF(r.kit);
        out.writeUTF(r.arena == null ? "" : r.arena);
        out.writeByte(r.rounds);
        out.writeByte(r.countdown);
        out.writeShort(r.seconds);
        writeLayout(out, r.firstLayout);
        writeLayout(out, r.secondLayout);
    }

    private static Request readRequest(DataInputStream in) throws IOException {
        UUID id = uuid(in);
        User first = new User(uuid(in), in.readUTF());
        User second = new User(uuid(in), in.readUTF());
        String kit = in.readUTF();
        String arena = in.readUTF();
        int rounds = in.readUnsignedByte();
        int countdown = in.readUnsignedByte();
        int seconds = in.readUnsignedShort();
        if (first.id.equals(second.id) || !first.name.matches("[.A-Za-z0-9_]{1,32}")
                || !second.name.matches("[.A-Za-z0-9_]{1,32}") || !kit.matches("[a-z0-9_-]{1,24}")
                || !arena.matches("[a-z0-9_-]{0,24}") || rounds < 1
                || countdown < 1 || countdown > 30 || seconds < 15 || seconds > 3600) {
            throw new IOException("Réglages invalides");
        }
        return new Request(id, first, second, kit, arena.isEmpty() ? null : arena,
                rounds, countdown, seconds, readLayout(in), readLayout(in));
    }

    private static void writeLayout(DataOutputStream out, Layout layout) throws IOException {
        out.writeUTF(layout.revision);
        out.writeByte(layout.held);
        for (int slot : layout.slots) {
            out.writeByte(slot);
        }
    }

    private static Layout readLayout(DataInputStream in) throws IOException {
        String revision = in.readUTF();
        int held = in.readUnsignedByte();
        var slots = new ArrayList<Integer>(37);
        for (int i = 0; i < 37; i++) {
            slots.add(in.readUnsignedByte());
        }
        return new Layout(revision, held, List.copyOf(slots));
    }

    private static void writeEnd(DataOutputStream out, End end) throws IOException {
        out.writeByte(end.outcome);
        out.writeUTF(end.message);
    }

    private static End readEnd(DataInputStream in, UUID id) throws IOException {
        int outcome = in.readByte();
        String message = in.readUTF();
        if (outcome < NO_RESULT || outcome > 1 || message.length() > 300) {
            throw new IOException("Résultat invalide");
        }
        return new End(id, outcome, message);
    }

    private static void uuid(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    private static UUID uuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }
}
