package mx.unison.assistant.service;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

// Comprime los adjuntos de un concentrado en un .zip (RF-16 y RF-18)
class ZipExporter {

    static final int MAX_FOLDER_NAME_LENGTH = 60;
    static final int MAX_FILE_BASE_NAME_LENGTH = 100;
    // Una extensión más larga se trata como parte del nombre
    private static final int MAX_EXTENSION_LENGTH = 10;
    private static final String EMPTY_NAME_REPLACEMENT = "sin_nombre";
    // Caracteres que Windows no acepta en nombres de archivo o carpeta
    private static final String FORBIDDEN_CHARACTERS = "\\/:*?\"<>|";
    private static final Set<String> RESERVED_WINDOWS_NAMES = Set.of("CON", "PRN", "AUX", "NUL");
    // COM1-COM9 y LPT1-LPT9; Windows también reserva los superíndices ¹ ² ³
    private static final String RESERVED_PORT_DIGITS = "123456789¹²³";

    // entries: cada nombre dentro del zip, separado con "/", y su archivo en disco
    void writeZip(Map<String, Path> entries, Path zipFile) throws IOException {
        Path parentDirectory = zipFile.toAbsolutePath().getParent();
        if (parentDirectory != null) {
            Files.createDirectories(parentDirectory);
        }
        try (OutputStream fileStream = Files.newOutputStream(zipFile);
             ZipOutputStream zipStream = new ZipOutputStream(fileStream, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, Path> entry : entries.entrySet()) {
                zipStream.putNextEntry(new ZipEntry(entry.getKey()));
                Files.copy(entry.getValue(), zipStream);
                zipStream.closeEntry();
            }
        }
    }

    // Limpia un nombre de carpeta para que se pueda extraer en Windows y macOS
    static String cleanFolderName(String text) {
        return cleanSegment(text, MAX_FOLDER_NAME_LENGTH);
    }

    static String uniqueFolderName(String folderName, Set<String> usedFolderNames) {
        String baseName = cleanFolderName(folderName);
        String candidate = baseName;
        int copyNumber = 2;
        while (!usedFolderNames.add(candidate.toLowerCase(Locale.ROOT))) {
            String suffix = " (" + copyNumber + ")";
            candidate = cutToLength(baseName, MAX_FOLDER_NAME_LENGTH - suffix.length()) + suffix;
            copyNumber++;
        }
        return candidate;
    }

    // Igual que cleanFolderName, pero conserva la extensión del archivo
    static String cleanFileName(String fileName) {
        String text = fileName != null ? toComposedForm(fileName).trim() : "";
        int dotIndex = findExtensionDot(text);
        if (dotIndex < 0) {
            return cleanSegment(text, MAX_FILE_BASE_NAME_LENGTH);
        }
        String baseName = cleanSegment(text.substring(0, dotIndex), MAX_FILE_BASE_NAME_LENGTH);
        String extension = removeUnsafeCharacters(text.substring(dotIndex + 1)).trim();
        if (extension.isEmpty()) {
            return baseName;
        }
        return baseName + "." + extension;
    }

    // Si el nombre ya se usó (sin importar mayúsculas), agrega " (2)", " (3)"... antes de la extensión
    static String uniqueEntryName(String folderPath, String fileName, Set<String> usedEntryNames) {
        String candidate = folderPath + "/" + fileName;
        int dotIndex = findExtensionDot(fileName);
        String baseName = fileName;
        String extension = "";
        if (dotIndex >= 0) {
            baseName = fileName.substring(0, dotIndex);
            extension = fileName.substring(dotIndex);
        }
        int copyNumber = 2;
        while (usedEntryNames.contains(candidate.toLowerCase(Locale.ROOT))) {
            candidate = folderPath + "/" + baseName + " (" + copyNumber + ")" + extension;
            copyNumber++;
        }
        usedEntryNames.add(candidate.toLowerCase(Locale.ROOT));
        return candidate;
    }

    private static String cleanSegment(String text, int maxLength) {
        String cleaned = removeUnsafeCharacters(text != null ? toComposedForm(text) : "").trim();
        cleaned = cutToLength(cleaned, maxLength);
        cleaned = removeTrailingDotsAndSpaces(cleaned);
        if (cleaned.isEmpty()) {
            return EMPTY_NAME_REPLACEMENT;
        }
        return avoidReservedName(cleaned);
    }

    // "é" puede guardarse como una letra o como "e" + acento; macOS los trata como el mismo nombre,
    // así que se unifican para que el sufijo " (2)" detecte el choque
    private static String toComposedForm(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC);
    }

    private static String removeUnsafeCharacters(String text) {
        StringBuilder cleaned = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            if (character < 0x20 || character == 0x7F) {
                // Saltos de línea, tabuladores y otros caracteres de control
                cleaned.append(' ');
            } else if (FORBIDDEN_CHARACTERS.indexOf(character) >= 0) {
                cleaned.append('-');
            } else {
                cleaned.append(character);
            }
        }
        return cleaned.toString();
    }

    private static String cutToLength(String text, int maxLength) {
        if (text.length() <= maxLength) {
            return text;
        }
        int cutIndex = maxLength;
        // No partir un carácter que ocupa dos posiciones (por ejemplo un emoji)
        if (Character.isLowSurrogate(text.charAt(cutIndex))) {
            cutIndex--;
        }
        return text.substring(0, cutIndex);
    }

    private static String removeTrailingDotsAndSpaces(String text) {
        int endIndex = text.length();
        while (endIndex > 0 && (text.charAt(endIndex - 1) == '.' || text.charAt(endIndex - 1) == ' ')) {
            endIndex--;
        }
        return text.substring(0, endIndex);
    }

    // CON.pdf se vuelve CON_.pdf porque Windows revisa la parte antes del primer punto
    private static String avoidReservedName(String name) {
        int firstDotIndex = name.indexOf('.');
        String firstPart = name;
        String rest = "";
        if (firstDotIndex >= 0) {
            firstPart = name.substring(0, firstDotIndex);
            rest = name.substring(firstDotIndex);
        }
        if (isReservedWindowsName(firstPart.trim())) {
            return firstPart + "_" + rest;
        }
        return name;
    }

    private static boolean isReservedWindowsName(String name) {
        String upperName = name.toUpperCase(Locale.ROOT);
        if (RESERVED_WINDOWS_NAMES.contains(upperName)) {
            return true;
        }
        if (upperName.length() != 4) {
            return false;
        }
        boolean isPortName = upperName.startsWith("COM") || upperName.startsWith("LPT");
        return isPortName && RESERVED_PORT_DIGITS.indexOf(upperName.charAt(3)) >= 0;
    }

    private static int findExtensionDot(String fileName) {
        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex <= 0 || dotIndex == fileName.length() - 1) {
            return -1;
        }
        if (fileName.length() - dotIndex - 1 > MAX_EXTENSION_LENGTH) {
            return -1;
        }
        return dotIndex;
    }
}
