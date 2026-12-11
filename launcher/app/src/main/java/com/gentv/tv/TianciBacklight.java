package com.gentv.tv;

import android.content.Context;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;

import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Skyworth 43H30 Tianci backlight protocol from Aerial TV (MIT, copyright 2026 pengchujin). */
final class TianciBacklight {
    private static final String CONNECTOR = "com.skyworth.framework.skysdk.ipc.IIPCConnector";
    private static final String RECEIVER = "com.skyworth.framework.skysdk.ipc.ICmdReceiver";
    private static final String KEY = "SKY_CFG_TV_MANUAL_BACKLIGHT_ADJUST";
    private static final String GET = "TC_SYSTEM_CMD_GET_CONFIG";
    private static final String SET = "TC_SYSTEM_CMD_SET_CONFIG";
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Pattern CURRENT = Pattern.compile("(^@str:|;)current=[0-9]+(?=;)");
    private static final FirmwareBinder SERVICE = new FirmwareBinder(
            "com.tianci.ipc/com.skyworth.tvos.ipcservice.SkyIPCService", CONNECTOR);

    private TianciBacklight() {}

    static boolean present(Context context) { return SERVICE.present(context); }

    static Integer level(Context context) {
        return use(context, channel -> levelFrom(channel.config(GET, KEY)));
    }

    static boolean set(Context context, int level) {
        if (level < 1 || level > 100) return false;
        return Boolean.TRUE.equals(use(context, channel -> {
            String before = channel.config(GET, KEY);
            if (levelFrom(before) == null) return false;
            Matcher field = CURRENT.matcher(before);
            if (!field.find()) return false;
            String request = before.substring(0, field.end(1)) + "current=" + level + before.substring(field.end());
            Map<String, String> result = fields(channel.config(SET, request));
            return "SKY_CONFIG_RET".equals(result.get("type")) && KEY.equals(result.get("name"))
                    && "true".equals(result.get("success")) && Integer.valueOf(level).equals(levelFrom(channel.config(GET, KEY)));
        }));
    }

    private static <T> T use(Context context, Function<Channel, T> action) {
        IBinder service = SERVICE.get(context);
        if (service == null) return null;
        Integer id = FirmwareBinder.transact(service, CONNECTOR, 1, null, Parcel::readInt);
        if (id == null || id <= 0) return null;
        try {
            Binder receiver = new Binder();
            receiver.attachInterface(null, RECEIVER);
            Boolean registered = FirmwareBinder.transact(service, CONNECTOR, 4, data -> {
                data.writeInt(id);
                data.writeString(context.getPackageName());
                data.writeStrongBinder(receiver);
            }, reply -> true);
            if (!Boolean.TRUE.equals(registered)) return null;
            Integer target = FirmwareBinder.transact(service, CONNECTOR, 5,
                    data -> data.writeString("com.tianci.system"), Parcel::readInt);
            return target == null || target < 0 ? null
                    : action.apply(new Channel(service, id, target, context.getPackageName()));
        } finally {
            FirmwareBinder.transact(service, CONNECTOR, 6, data -> data.writeInt(id), reply -> true);
        }
    }

    private static final class Channel {
        final IBinder service;
        final int id;
        final int target;
        final String packageName;

        Channel(IBinder service, int id, int target, String packageName) {
            this.service = service;
            this.id = id;
            this.target = target;
            this.packageName = packageName;
        }

        String config(String command, String body) {
            Parcel header = Parcel.obtain();
            try {
                header.writeString("tianci://" + packageName + "/" + TianciBacklight.class.getName());
                header.writeString("tianci://com.tianci.system/com.tianci.system.SystemService?cmd=" + command);
                header.writeString(command);
                header.writeString("MAX");
                header.writeString(UUID.randomUUID().toString());
                header.writeByte((byte) 1);
                header.writeByte((byte) 0);
                header.writeString(Integer.toString(id));
                header.writeString("");
                byte[] packed = FirmwareBinder.transact(service, CONNECTOR, 3, data -> {
                    data.writeInt(target);
                    data.writeByteArray(header.marshall());
                    data.writeByteArray(body.getBytes(UTF8));
                }, Parcel::createByteArray);
                return unpack(packed);
            } finally {
                header.recycle();
            }
        }
    }

    private static String unpack(byte[] packed) {
        if (packed == null || packed.length < 16) return null;
        Parcel envelope = Parcel.obtain();
        try {
            envelope.unmarshall(packed, 0, packed.length);
            envelope.setDataPosition(0);
            int headerSize = envelope.readInt();
            if (headerSize < 0 || headerSize > packed.length - 16 || envelope.readInt() != headerSize) return null;
            envelope.setDataPosition(8 + ((headerSize + 3) & ~3));
            int bodySize = envelope.readInt();
            if (bodySize < 1 || bodySize > envelope.dataAvail() - 4) return null;
            byte[] body = new byte[bodySize];
            envelope.readByteArray(body);
            return new String(body, UTF8);
        } catch (RuntimeException malformed) {
            return null;
        } finally {
            envelope.recycle();
        }
    }

    private static Integer levelFrom(String body) {
        Map<String, String> values = fields(body);
        if (!"SKY_CONFIG_RANGE".equals(values.get("type")) || !KEY.equals(values.get("name"))
                || !"true".equals(values.get("enable")) || !"0".equals(values.get("min"))
                || !"100".equals(values.get("max"))) return null;
        try {
            int value = Integer.parseInt(values.get("current"));
            return value >= 1 && value <= 100 ? value : null;
        } catch (NumberFormatException malformed) {
            return null;
        }
    }

    private static Map<String, String> fields(String body) {
        Map<String, String> result = new HashMap<>();
        if (body == null || !body.startsWith("@str:") || !body.endsWith(";")) return result;
        for (String field : body.substring(5).split(";")) {
            int equal = field.indexOf('=');
            if (equal <= 0 || result.put(field.substring(0, equal), field.substring(equal + 1)) != null) {
                result.clear();
                break;
            }
        }
        return result;
    }
}
