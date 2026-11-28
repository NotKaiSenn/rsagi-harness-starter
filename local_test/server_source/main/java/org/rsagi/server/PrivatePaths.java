package org.rsagi.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.util.EnumSet;
import java.util.List;

/** Restrict organizer-private files on POSIX and Windows ACL filesystems. */
public final class PrivatePaths {
    private PrivatePaths() {}

    public static void directory(Path path) throws IOException {
        Files.createDirectories(path);
        secure(path, true);
    }

    public static void file(Path path) throws IOException {
        secure(path, false);
    }

    public static void createFile(Path path) throws IOException {
        if (Files.getFileStore(path.getParent()).supportsFileAttributeView("posix")) {
            Files.createFile(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } else {
            // Parent must already be secured so newly-created entries inherit a private ACL.
            Files.createFile(path);
            secure(path, false);
        }
    }

    private static void secure(Path path, boolean directory) throws IOException {
        if (Files.getFileStore(path).supportsFileAttributeView("posix")) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(directory ? "rwx------" : "rw-------"));
            return;
        }
        AclFileAttributeView view=Files.getFileAttributeView(path,AclFileAttributeView.class);
        if (view == null) throw new IOException("No supported private-file permission view");
        UserPrincipal owner=Files.getOwner(path);
        AclEntry.Builder builder=AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(owner)
                .setPermissions(EnumSet.allOf(AclEntryPermission.class));
        if (directory) builder.setFlags(AclEntryFlag.FILE_INHERIT,AclEntryFlag.DIRECTORY_INHERIT);
        view.setAcl(List.of(builder.build()));
        for (AclEntry entry : view.getAcl()) {
            if (entry.type()==AclEntryType.ALLOW && !entry.principal().equals(owner))
                throw new IOException("Private ACL includes an unexpected principal");
        }
    }
}
