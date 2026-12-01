package mx.unison.assistant.service;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import mx.unison.assistant.data.DatabaseBackup;
import mx.unison.assistant.data.DatabaseConnection;
import mx.unison.assistant.data.UsuarioDAO;
import mx.unison.assistant.data.UsuarioDAO.Credentials;

public final class BackupService {
    private static final Logger LOGGER = Logger.getLogger(BackupService.class.getName());
    private static final String DATABASE_ENTRY = "base_datos.db";
    private static final String MANIFEST_ENTRY = "manifest.properties";
    private static final String ATTACHMENTS_ENTRY = DocumentoService.ROOT_ATTACHMENTS_DIR;
    private static final long MAX_BYTES = 4L * 1024 * 1024 * 1024;
    private static final int MAX_ENTRIES = 50_000;
    private static final int MAX_MANIFEST_BYTES = 64 * 1024;
    private static final String INVALID_PATH = "El respaldo contiene una ruta no permitida.";
    private static final String LIMIT_MESSAGE = "El respaldo excede el límite de tamaño o de archivos.";
    private static final Pattern INVALID_NAME = Pattern.compile(
            ".*[\\\\:<>\"|?*\\p{Cntrl}].*|(?i:(CON|PRN|AUX|NUL|COM[0-9¹²³]|LPT[0-9¹²³])(?:\\..*)?)");

    private final DocumentoService documentoService;
    private final AlertaService alertaService;
    private final UsuarioDAO usuarioDAO;

    public record ImportResult(boolean userChanged) {}

    public BackupService(DocumentoService documentoService, AlertaService alertaService, UsuarioDAO usuarioDAO) {
        this.documentoService = documentoService;
        this.alertaService = alertaService;
        this.usuarioDAO = usuarioDAO;
    }

    public void exportPackage(Path targetZipFile) throws IOException, SQLException {
        Path target = targetZipFile.toAbsolutePath().normalize();
        synchronized (DatabaseConnection.class) {
            validateDestination(target);
            try (Workspace workspace = new Workspace(Files.createTempDirectory("asistente-snapshot-"))) {
                Path snapshot = workspace.directory.resolve(DATABASE_ENTRY);
                int schemaVersion = DatabaseBackup.snapshot(snapshot);
                Path tempZipFile = Files.createTempFile(target.getParent(), ".asistente-respaldo-", ".tmp");
                try {
                    writePackage(tempZipFile, snapshot, schemaVersion);
                    Files.move(tempZipFile, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(tempZipFile);
                }
            }
        }
    }

    private void validateDestination(Path target) throws IOException {
        if (Files.isDirectory(target) || documentoService.isInsideAttachmentsDir(target)) {
            throw new IOException("Elige un archivo ZIP fuera de la carpeta de adjuntos.");
        }
        for (Path databaseFile : databaseFiles(databasePath())) {
            if (target.equals(databaseFile) || (Files.exists(target) && Files.exists(databaseFile)
                    && Files.isSameFile(target, databaseFile))) {
                throw new IOException("El respaldo no puede sustituir un archivo de la base de datos.");
            }
        }
    }

    private void writePackage(Path tempZipFile, Path snapshot, int schemaVersion) throws IOException {
        Properties manifest = new Properties();
        manifest.setProperty("schemaVersion", Integer.toString(schemaVersion));
        manifest.setProperty("dbSha256", sha256(snapshot));
        manifest.setProperty("exportedAt", Instant.now().toString());
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(tempZipFile)))) {
            PackageLimits limits = new PackageLimits();
            writeFile(zip, DATABASE_ENTRY, snapshot, limits);
            int fileCount = writeAttachments(zip, documentoService.attachmentsDirectory(), limits);
            manifest.setProperty("fileCount", Integer.toString(fileCount));

            ByteArrayOutputStream manifestBytes = new ByteArrayOutputStream();
            manifest.store(manifestBytes, null);
            limits.addEntry();
            limits.addBytes(manifestBytes.size());
            zip.putNextEntry(new ZipEntry(MANIFEST_ENTRY));
            manifestBytes.writeTo(zip);
            zip.closeEntry();
        }
    }

    private static int writeAttachments(ZipOutputStream zip, Path root, PackageLimits limits) throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            return 0;
        }
        AttachmentWriter writer = new AttachmentWriter(zip, root, limits);
        Files.walkFileTree(root, writer);
        return writer.fileCount;
    }

    private static String attachmentEntry(Path root, Path file) throws IOException {
        String relativePath = root.relativize(file).toString().replace(java.io.File.separatorChar, '/');
        if (relativePath.isEmpty()) {
            return ATTACHMENTS_ENTRY;
        }
        safeRelativePath(relativePath);
        return ATTACHMENTS_ENTRY + "/" + relativePath;
    }

    private static void writeFile(ZipOutputStream zip, String name, Path file, PackageLimits limits)
            throws IOException {
        limits.addEntry();
        zip.putNextEntry(new ZipEntry(name));
        try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            copyLimited(input, zip, limits, MAX_BYTES);
        }
        zip.closeEntry();
    }

    public ImportResult importPackage(Path sourceZipFile) throws IOException, SQLException {
        synchronized (DatabaseConnection.class) {
            Path database = databasePath();
            Path attachments = documentoService.attachmentsDirectory();
            Files.createDirectories(database.getParent());
            Files.createDirectories(attachments.getParent());
            try (Workspace databaseWorkspace = new Workspace(Files.createTempDirectory(
                         database.getParent(), ".asistente-importacion-"));
                 Workspace attachmentsWorkspace = new Workspace(Files.createTempDirectory(
                         attachments.getParent(), ".asistente-adjuntos-"))) {
                Path extractedDatabase = databaseWorkspace.directory.resolve(DATABASE_ENTRY);
                Path extractedAttachments = Files.createDirectory(attachmentsWorkspace.directory.resolve(ATTACHMENTS_ENTRY));
                int fileCount = unpack(sourceZipFile, databaseWorkspace.directory, extractedAttachments);
                int schemaVersion = verifyManifest(databaseWorkspace.directory, extractedDatabase, fileCount);
                Optional<Credentials> incomingUser = DatabaseBackup.validateAndMigrate(
                        extractedDatabase, schemaVersion, BackupService::validateDocumentPath);
                Optional<Credentials> currentUser = usuarioDAO.findCredentials();
                replaceLocalFiles(database, extractedDatabase, attachments, extractedAttachments,
                        databaseWorkspace, attachmentsWorkspace);
                createImportedDatabaseBackup();
                return new ImportResult(!currentUser.equals(incomingUser));
            }
        }
    }

    private static void createImportedDatabaseBackup() {
        try {
            DatabaseConnection.createBackup();
        } catch (IOException | SQLException | RuntimeException failure) {
            LOGGER.log(Level.WARNING, "No se pudo crear una copia de la base de datos importada.", failure);
        }
    }

    private static int unpack(Path sourceZipFile, Path databaseWorkspace, Path extractedAttachments)
            throws IOException {
        Set<String> seenEntries = new HashSet<>();
        PackageLimits limits = new PackageLimits();
        int fileCount = 0;
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(Files.newInputStream(sourceZipFile)))) {
            ZipEntry entry = zip.getNextEntry();
            while (entry != null) {
                limits.addEntry();
                String entryName = entry.isDirectory()
                        ? entry.getName().substring(0, entry.getName().length() - 1) : entry.getName();
                Path entryPath = safeRelativePath(entryName);
                if (!seenEntries.add(entryName.toLowerCase(Locale.ROOT))) {
                    throw new IOException("El respaldo contiene rutas duplicadas.");
                }
                if (entryName.equals(DATABASE_ENTRY) || entryName.equals(MANIFEST_ENTRY)) {
                    if (entry.isDirectory()) {
                        throw new IOException(INVALID_PATH);
                    }
                    long entryLimit = entryName.equals(MANIFEST_ENTRY) ? MAX_MANIFEST_BYTES : MAX_BYTES;
                    extractFile(zip, databaseWorkspace.resolve(entryPath), limits, entryLimit);
                } else {
                    Path target = attachmentTarget(extractedAttachments, entryPath, entry.isDirectory());
                    extractAttachment(zip, target, entry.isDirectory(), limits);
                    if (!entry.isDirectory()) {
                        fileCount++;
                    }
                }
                zip.closeEntry();
                entry = zip.getNextEntry();
            }
        }
        return fileCount;
    }

    private static void extractAttachment(ZipInputStream zip, Path target, boolean directory, PackageLimits limits)
            throws IOException {
        if (directory) {
            if (zip.read() != -1) {
                throw new IOException("El respaldo contiene una carpeta con datos.");
            }
            Files.createDirectories(target);
            return;
        }
        Files.createDirectories(target.getParent());
        extractFile(zip, target, limits, MAX_BYTES);
    }

    private static Path attachmentTarget(Path attachments, Path entryPath, boolean directory) throws IOException {
        if (!ATTACHMENTS_ENTRY.equals(entryPath.getName(0).toString())) {
            throw new IOException(INVALID_PATH);
        }
        if (entryPath.getNameCount() == 1) {
            if (directory) {
                return attachments;
            }
            throw new IOException(INVALID_PATH);
        }
        Path target = attachments.resolve(entryPath.subpath(1, entryPath.getNameCount())).normalize();
        if (!target.startsWith(attachments) || target.equals(attachments)) {
            throw new IOException(INVALID_PATH);
        }
        return target;
    }

    private static void extractFile(InputStream zip, Path target, PackageLimits limits, long entryLimit)
            throws IOException {
        try (OutputStream output = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE)) {
            copyLimited(zip, output, limits, entryLimit);
        }
    }

    private static void copyLimited(InputStream input, OutputStream output, PackageLimits limits, long entryLimit)
            throws IOException {
        byte[] buffer = new byte[16 * 1024];
        long entrySize = 0;
        for (int bytesRead; (bytesRead = input.read(buffer)) != -1;) {
            entrySize += bytesRead;
            if (entrySize > entryLimit) {
                throw new IOException(LIMIT_MESSAGE);
            }
            limits.addBytes(bytesRead);
            output.write(buffer, 0, bytesRead);
        }
    }

    private static int verifyManifest(Path workspace, Path database, int fileCount) throws IOException {
        Path manifestFile = workspace.resolve(MANIFEST_ENTRY);
        if (!Files.isRegularFile(database) || !Files.isRegularFile(manifestFile) || Files.size(database) == 0) {
            throw new IOException("El respaldo debe contener la base de datos y el manifiesto.");
        }
        Properties manifest = new Properties();
        try (InputStream input = Files.newInputStream(manifestFile)) {
            manifest.load(input);
            if (!sha256(database).equalsIgnoreCase(manifest.getProperty("dbSha256"))) {
                throw new IOException("La huella SHA-256 de la base de datos no coincide con el manifiesto.");
            }
            if (Integer.parseInt(manifest.getProperty("fileCount")) != fileCount) {
                throw new IOException("El número de adjuntos no coincide con el manifiesto.");
            }
            return Integer.parseInt(manifest.getProperty("schemaVersion"));
        } catch (IllegalArgumentException malformedManifest) {
            throw new IOException("El manifiesto del respaldo no es válido.", malformedManifest);
        }
    }

    private static void validateDocumentPath(String storedPath) throws IOException {
        if (storedPath == null) {
            throw new IOException(INVALID_PATH);
        }
        Path relativePath = safeRelativePath(storedPath.replace('\\', '/'));
        if (relativePath.getNameCount() == 1 && ATTACHMENTS_ENTRY.equalsIgnoreCase(relativePath.toString())) {
            throw new IOException(INVALID_PATH);
        }
    }

    private static Path safeRelativePath(String name) throws IOException {
        for (String part : name.split("/", -1)) {
            if (part.isEmpty() || part.endsWith(".") || part.endsWith(" ") || INVALID_NAME.matcher(part).matches()) {
                throw new IOException(INVALID_PATH);
            }
        }
        try {
            Path path = Path.of(name);
            if (path.isAbsolute() || path.getRoot() != null || !path.normalize().equals(path)) {
                throw new IOException(INVALID_PATH);
            }
            return path;
        } catch (InvalidPathException invalidPath) {
            throw new IOException(INVALID_PATH, invalidPath);
        }
    }

    private void replaceLocalFiles(Path database, Path extractedDatabase, Path attachments, Path extractedAttachments,
            Workspace databaseWorkspace, Workspace attachmentsWorkspace) throws IOException, SQLException {
        List<MovedFile> originalFiles = new ArrayList<>();
        boolean databaseInstalled = false;
        boolean attachmentsInstalled = false;
        try {
            for (Path databaseFile : databaseFiles(database)) {
                moveAside(databaseFile, databaseWorkspace.directory.resolve("original-" + databaseFile.getFileName()),
                        originalFiles);
            }
            Path originalAttachments = documentoService.moveAllFilesAside(
                    attachmentsWorkspace.directory.resolve("original-adjuntos"));
            if (originalAttachments != null) {
                originalFiles.add(new MovedFile(attachments, originalAttachments));
            }
            Files.move(extractedDatabase, database, StandardCopyOption.ATOMIC_MOVE);
            databaseInstalled = true;
            Files.move(extractedAttachments, attachments, StandardCopyOption.ATOMIC_MOVE);
            attachmentsInstalled = true;
            DatabaseConnection.resetInitialization();
            alertaService.checkAlerts();
            // Las copias automáticas anteriores corresponden a los adjuntos sustituidos.
            DatabaseConnection.clearBackups();
            alertaService.clearReadKeys();
        } catch (IOException | SQLException | RuntimeException failure) {
            int previousFailures = failure.getSuppressed().length;
            if (attachmentsInstalled) {
                undo(() -> Files.move(attachments, extractedAttachments, StandardCopyOption.ATOMIC_MOVE), failure);
            }
            if (databaseInstalled) {
                for (Path databaseFile : databaseFiles(database)) {
                    undo(() -> Files.deleteIfExists(databaseFile), failure);
                }
            }
            for (MovedFile movedFile : originalFiles.reversed()) {
                undo(() -> Files.move(movedFile.aside(), movedFile.original(), StandardCopyOption.ATOMIC_MOVE), failure);
            }
            DatabaseConnection.resetInitialization();
            if (failure.getSuppressed().length > previousFailures) {
                databaseWorkspace.preserve = true;
                attachmentsWorkspace.preserve = true;
                throw new IOException("No se pudo completar la importación ni restaurar todos los archivos. "
                        + "Revisa " + databaseWorkspace.directory + " y " + attachmentsWorkspace.directory + ".", failure);
            }
            throw failure;
        }
    }

    private static void moveAside(Path original, Path aside, List<MovedFile> movedFiles) throws IOException {
        if (Files.exists(original, LinkOption.NOFOLLOW_LINKS)) {
            Files.move(original, aside, StandardCopyOption.ATOMIC_MOVE);
            movedFiles.add(new MovedFile(original, aside));
        }
    }

    private static void undo(FileOperation operation, Exception failure) {
        try {
            operation.run();
        } catch (IOException | RuntimeException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
        }
    }

    private static Path databasePath() {
        return Path.of(DatabaseConnection.getDbFilePath()).toAbsolutePath().normalize();
    }

    private static List<Path> databaseFiles(Path database) {
        String name = database.getFileName().toString();
        return List.of(database, database.resolveSibling(name + "-wal"), database.resolveSibling(name + "-shm"));
    }

    private static String sha256(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 no está disponible.", failure);
        }
        try (InputStream input = Files.newInputStream(file)) {
            byte[] buffer = new byte[16 * 1024];
            for (int bytesRead; (bytesRead = input.read(buffer)) != -1;) {
                digest.update(buffer, 0, bytesRead);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static final class AttachmentWriter extends SimpleFileVisitor<Path> {
        private final ZipOutputStream zip;
        private final Path root;
        private final PackageLimits limits;
        private int fileCount;

        AttachmentWriter(ZipOutputStream zip, Path root, PackageLimits limits) {
            this.zip = zip;
            this.root = root;
            this.limits = limits;
        }

        @Override
        public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
            if (attributes.isOther() || Files.isSymbolicLink(directory)) {
                throw new IOException("La carpeta de adjuntos contiene un enlace.");
            }
            limits.addEntry();
            zip.putNextEntry(new ZipEntry(attachmentEntry(root, directory) + "/"));
            zip.closeEntry();
            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
            if (!attributes.isRegularFile() || Files.isSymbolicLink(file) || file.equals(root)) {
                throw new IOException("La carpeta de adjuntos contiene un archivo no compatible.");
            }
            writeFile(zip, attachmentEntry(root, file), file, limits);
            fileCount++;
            return FileVisitResult.CONTINUE;
        }
    }

    private static final class PackageLimits {
        private long bytes;
        private int entries;

        void addBytes(int byteCount) throws IOException {
            bytes += byteCount;
            if (bytes > MAX_BYTES) {
                throw new IOException(LIMIT_MESSAGE);
            }
        }

        void addEntry() throws IOException {
            if (++entries > MAX_ENTRIES) {
                throw new IOException(LIMIT_MESSAGE);
            }
        }
    }

    private static final class Workspace implements AutoCloseable {
        private final Path directory;
        private boolean preserve;

        Workspace(Path directory) {
            this.directory = directory;
        }

        @Override
        public void close() {
            if (preserve) {
                return;
            }
            try {
                Files.walkFileTree(directory, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                        Files.delete(file);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path folder, IOException failure) throws IOException {
                        if (failure != null) {
                            throw failure;
                        }
                        Files.delete(folder);
                        return FileVisitResult.CONTINUE;
                    }
                });
            } catch (IOException | SecurityException failure) {
                LOGGER.log(Level.WARNING, "No se pudo limpiar la carpeta temporal " + directory, failure);
            }
        }
    }

    private record MovedFile(Path original, Path aside) {}

    @FunctionalInterface
    private interface FileOperation {
        void run() throws IOException;
    }
}
