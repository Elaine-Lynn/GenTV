package com.gentv.tv;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

/** Binds only enabled, exported system services using their verified interfaces. */
final class FirmwareBinder {
    private final ComponentName component;
    private final String descriptor;
    private Connection connection;

    FirmwareBinder(String component, String descriptor) {
        this.component = ComponentName.unflattenFromString(component);
        this.descriptor = descriptor;
    }

    boolean present(Context context) {
        try {
            ServiceInfo info = context.getPackageManager().getServiceInfo(component, 0);
            return SystemSettings.blockedBy(context, info, info.permission, true) == null;
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
    }

    IBinder get(Context context) {
        if (Looper.myLooper() == Looper.getMainLooper()) return null;
        Connection candidate = connect(context);
        if (candidate == null) return null;
        try {
            if (!candidate.ready.await(1500, TimeUnit.MILLISECONDS)) {
                disconnect(candidate);
                return null;
            }
            IBinder target = candidate.binder;
            if (target != null && target.isBinderAlive() && descriptor.equals(target.getInterfaceDescriptor())) {
                return target;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (RemoteException | RuntimeException unavailable) {
            // A dead or incompatible service can reconnect on the next operation.
        }
        disconnect(candidate);
        return null;
    }

    private synchronized Connection connect(Context context) {
        if (connection != null) return connection;
        if (!present(context)) return null;
        Connection candidate = new Connection(context.getApplicationContext());
        connection = candidate;
        try {
            if (candidate.app.bindService(new Intent().setComponent(component), candidate, Context.BIND_AUTO_CREATE)) {
                return candidate;
            }
        } catch (RuntimeException unavailable) {
            // A check and a bind can race with the service being disabled.
        }
        disconnect(candidate);
        return null;
    }

    private void disconnect(Connection candidate) {
        synchronized (this) {
            if (connection != candidate) return;
            connection = null;
            candidate.binder = null;
            candidate.ready.countDown();
        }
        try { candidate.app.unbindService(candidate); }
        catch (RuntimeException unavailable) { /* No binding was established. */ }
    }

    private final class Connection implements ServiceConnection {
        final Context app;
        final CountDownLatch ready = new CountDownLatch(1);
        volatile IBinder binder;

        Connection(Context app) { this.app = app; }

        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            synchronized (FirmwareBinder.this) {
                if (connection != this) return;
                binder = service;
                ready.countDown();
            }
        }

        @Override public void onServiceDisconnected(ComponentName name) { disconnect(this); }
        @Override public void onBindingDied(ComponentName name) { disconnect(this); }
        @Override public void onNullBinding(ComponentName name) { disconnect(this); }
    }

    <T> T call(Context context, int code, Consumer<Parcel> write, Function<Parcel, T> read) {
        return transact(get(context), descriptor, code, write, read);
    }

    static <T> T transact(IBinder target, String descriptor, int code,
                          Consumer<Parcel> write, Function<Parcel, T> read) {
        if (target == null) return null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(descriptor);
            if (write != null) write.accept(data);
            if (!target.transact(code, data, reply, 0)) return null;
            reply.readException();
            return read.apply(reply);
        } catch (RemoteException | RuntimeException unavailable) {
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
