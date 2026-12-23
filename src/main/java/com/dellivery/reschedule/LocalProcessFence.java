package com.dellivery.reschedule;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/**
 * Loopback-only process exclusivity. The stable directory must remain intact while any local app is running.
 * A second JVM cannot obtain the file lock until the old JVM closes or terminates.
 */
final class LocalProcessFence implements AutoCloseable {
    private final FileChannel channel;
    private final FileLock lock;
    final UUID owner=UUID.randomUUID();
    final String scope;

    LocalProcessFence(String fingerprint,Path directory) {
        try {
            Files.createDirectories(directory);
            Path canonical=directory.toRealPath();
            scope=EvidenceDigest.sha256(canonical.toString());
            channel=FileChannel.open(canonical.resolve(fingerprint+".lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
            try {
                lock=channel.tryLock();
                if(lock==null)throw new IllegalStateException("Another controlled sender owns this key");
            } catch(RuntimeException|IOException failure) {
                channel.close();
                throw failure;
            }
        } catch(IOException|java.nio.channels.OverlappingFileLockException failure) {
            throw new IllegalStateException("Controlled sender lock unavailable");
        }
    }

    boolean active() {return lock.isValid();}
    @Override public void close() {
        try {lock.close();channel.close();}
        catch(IOException failure){throw new IllegalStateException("Controlled sender lock release failed");}
    }
}
