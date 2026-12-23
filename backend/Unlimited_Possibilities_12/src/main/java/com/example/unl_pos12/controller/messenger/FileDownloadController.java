package com.example.unl_pos12.controller.messenger;

import com.example.unl_pos12.model.messenger.Message;
import com.example.unl_pos12.service.MessageService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpRange;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@RestController
@RequestMapping({"/uploads", "/api/files"}) // Поддержка обоих путей...
public class FileDownloadController {

    @Autowired // ДОБАВЛЕНО
    private MessageService messageService; // Для доступа к messageType

    /**
     * Сколько отдавать за один заход, когда проигрыватель просит «от сих».
     *
     * Запрошенный конец часто равен концу файла: проигрыватель берёт всё
     * оставшееся. Отдавать весь хвост — значит снова гнать ролик целиком,
     * ради чего всё и затевалось. Поэтому режем по мегабайту: следующий
     * кусок он попросит сам.
     */
    private static final long КУСОК = 1024L * 1024;

    @GetMapping({"/{filename:.+}", "/download/{filename:.+}"}) // Поддержка /uploads/photo.jpg и /api/files/download/photo.jpg
    public ResponseEntity<?> downloadFile(
            @PathVariable String filename,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String диапазон,
            jakarta.servlet.http.HttpServletResponse ответ) {
        try {
            // Декодируем имя файла
            String decodedFilename = URLDecoder.decode(filename, StandardCharsets.UTF_8.toString());
            Path filePath = com.example.unl_pos12.service.StoragePaths.uploads().resolve(decodedFilename).normalize();
            Resource resource = new UrlResource(filePath.toUri());

            if (resource.exists() && resource.isReadable()) {
                // Проверяем messageType и contentType для файла
                String mimeType = Files.probeContentType(filePath);
                String fileUrl = "https://unlimitedpossibilities12.org/api/files/download/" + decodedFilename;
                Message message = messageService.findByFileUrl(fileUrl);
                if (message != null && message.getContentType() != null) {
                    mimeType = message.getContentType();
                    System.out.println("Serving file: " + decodedFilename + " with Content-Type: " + mimeType + " (messageType=" + message.getMessageType() + ")");
                } else if (decodedFilename.endsWith(".webm")) {
                    mimeType = "audio/webm;codecs=opus"; // Fallback для .webm
                    System.err.println("Warning: Serving .webm file: " + decodedFilename + " as audio/webm;codecs=opus (messageType=" + (message != null ? message.getMessageType() : "not found") + ")");
                } else if (mimeType == null) {
                    mimeType = determineMimeType(decodedFilename);
                }

                /*
                  Видео отдаём иначе, чем всё прочее.

                  Прежде заголовок Accept-Ranges обещал выдачу по кускам, но
                  запроса Range никто не разбирал — файл всегда уходил целиком
                  и с пометкой «скачать». Для голосовых это сходило, а ролик
                  из-за этого нельзя перемотать: чтобы увидеть середину, его
                  приходилось выкачать весь.
                 */
                boolean видео = com.example.unl_pos12.service.MessageService
                        .видеоли(mimeType, decodedFilename);
                if (видео) {
                    /*
                      Пишем ответ сами, а не отдаём Spring готовый объект:
                      преобразователь для кусков ресурса в этом приложении не
                      зарегистрирован, и на каждый запрос с Range выходила
                      пятисотая. Возврат null означает «ответ уже написан».
                     */
                    отдатьВидео(filePath, mimeType, resource.getFilename(), диапазон, ответ);
                    return null;
                }

                // Проверка Content-Length
                long contentLength = resource.contentLength();
                System.out.println("Serving file: " + decodedFilename + ", Content-Length: " + contentLength);
                if (contentLength <= 0) {
                    System.err.println("Warning: Content-Length is 0 or negative for file: " + decodedFilename);
                }

                // Устанавливаем заголовки
                return ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(mimeType))
                        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + resource.getFilename() + "\"")
                        .header(HttpHeaders.CONTENT_LENGTH, String.valueOf(contentLength))
                        .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                        .header(HttpHeaders.CONNECTION, "keep-alive")
                        .body(resource);
            } else {
                System.out.println("File not found: " + decodedFilename);
                return ResponseEntity.status(404).body(null);
            }
        } catch (Exception e) {
            System.err.println("Error downloading file: " + e.getMessage());
            e.printStackTrace();
            return ResponseEntity.status(500).body(null);
        }
    }

    /**
     * Отдача видео: целиком или куском, если проигрыватель просит «от сих».
     *
     * Прежде заголовок Accept-Ranges обещал выдачу по кускам, но запроса
     * Range никто не разбирал — файл всегда уходил целиком и с пометкой
     * «скачать». Для голосовых это сходило, а ролик из-за этого нельзя было
     * перемотать: чтобы увидеть середину, приходилось выкачать весь.
     */
    private void отдатьВидео(Path файл, String типСодержимого, String имя,
                             String диапазон, jakarta.servlet.http.HttpServletResponse ответ) throws Exception {
        long длина = Files.size(файл);
        long начало = 0;
        long конец = длина - 1;
        boolean кусок = false;

        if (диапазон != null && !диапазон.isBlank()) {
            try {
                HttpRange просьба = HttpRange.parseRanges(диапазон).get(0);
                начало = просьба.getRangeStart(длина);
                конец = просьба.getRangeEnd(длина);
                кусок = true;
            } catch (IllegalArgumentException плохаяПросьба) {
                // Непонятный Range — отдаём файл целиком, это лучше отказа.
                System.err.println("Не разобрал Range '" + диапазон + "': " + плохаяПросьба.getMessage());
            }
        }

        /*
          Режем по мегабайту только то, что просили куском.
          
          Прежде потолок стоял на любом запросе — и обычная выдача, без
          всякого Range, обрывалась на первом мегабайте, но с пометкой «вот
          весь файл» (200 и Content-Length в мегабайт). Ролики меньше
          мегабайта этого не замечали, а первый же больший приходил
          обрубком: в браузере ползунок стоял на месте и время бежало в
          бесконечность, на телефоне проигрыватель падал на разборе — хвоста
          с описанием дорожек в обрубке просто нет.
         */
        long сколько = конец - начало + 1;
        if (кусок) {
            сколько = Math.min(КУСОК, сколько);
            конец = начало + сколько - 1;
        }

        ответ.setStatus(кусок ? HttpStatus.PARTIAL_CONTENT.value() : HttpStatus.OK.value());
        ответ.setContentType(типСодержимого);
        ответ.setHeader(HttpHeaders.ACCEPT_RANGES, "bytes");
        ответ.setHeader(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + имя + "\"");
        ответ.setHeader(HttpHeaders.CONTENT_LENGTH, String.valueOf(сколько));
        if (кусок) {
            ответ.setHeader(HttpHeaders.CONTENT_RANGE, "bytes " + начало + "-" + конец + "/" + длина);
        }

        try (java.io.InputStream чтение = Files.newInputStream(файл);
             java.io.OutputStream письмо = ответ.getOutputStream()) {
            long пропущено = чтение.skip(начало);
            if (пропущено < начало) {
                System.err.println("Не удалось отмотать к " + начало + " в файле " + имя);
            }
            byte[] ведро = new byte[64 * 1024];
            long осталось = сколько;
            int взято;
            while (осталось > 0
                    && (взято = чтение.read(ведро, 0, (int) Math.min(ведро.length, осталось))) != -1) {
                письмо.write(ведро, 0, взято);
                осталось -= взято;
            }
            письмо.flush();
        }
    }

    /**
     * Сколько места занято на томе.
     *
     * Видео копится незаметно и место не освобождается само: тома пять
     * гигабайт, и упереться в потолок лучше заранее зная, а не в тот день,
     * когда перестанут отправляться сообщения.
     *
     * Обход папки не бесплатен, поэтому ответ держим минуту: чаще эти цифры
     * всё равно не меняются на глаз.
     */
    private static long занятоБайт = -1;
    private static long когдаСчитали = 0;

    @GetMapping("/usage")
    public ResponseEntity<java.util.Map<String, Object>> usage() {
        long теперь = System.currentTimeMillis();
        if (занятоБайт < 0 || теперь - когдаСчитали > 60_000) {
            занятоБайт = объём(com.example.unl_pos12.service.StoragePaths.root());
            когдаСчитали = теперь;
        }
        String предел = System.getenv("VOLUME_LIMIT_BYTES");
        long потолок = 5L * 1024 * 1024 * 1024; // том Railway, если не задано иное
        if (предел != null && !предел.isBlank()) {
            try {
                потолок = Long.parseLong(предел.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        java.util.Map<String, Object> ответ = new java.util.LinkedHashMap<>();
        ответ.put("usedBytes", занятоБайт);
        ответ.put("limitBytes", потолок);
        return ResponseEntity.ok(ответ);
    }

    private long объём(Path корень) {
        try (java.util.stream.Stream<Path> обход = Files.walk(корень)) {
            return обход.filter(Files::isRegularFile).mapToLong(путь -> {
                try {
                    return Files.size(путь);
                } catch (Exception e) {
                    return 0L;
                }
            }).sum();
        } catch (Exception e) {
            System.err.println("Не удалось посчитать занятое место: " + e.getMessage());
            return -1;
        }
    }

    @GetMapping("/download/encrypted/{filename:.+}") // Для секретных чатов: /api/files/download/encrypted/<filename>
    public ResponseEntity<Resource> downloadEncryptedFile(@PathVariable String filename) {
        try {
            // Декодируем имя файла
            String decodedFilename = URLDecoder.decode(filename, StandardCharsets.UTF_8.toString());
            Path filePath = com.example.unl_pos12.service.StoragePaths.encrypted().resolve(decodedFilename).normalize();
            Resource resource = new UrlResource(filePath.toUri());

            if (resource.exists() && resource.isReadable()) {
                // Проверяем messageType и contentType для файла
                String mimeType = "application/octet-stream"; // Зашифрованные файлы как octet-stream
                String fileUrl = "https://unlimitedpossibilities12.org/api/files/download/encrypted/" + decodedFilename;
                Message message = messageService.findByFileUrl(fileUrl);
                if (message != null && message.getContentType() != null) {
                    mimeType = message.getContentType();
                    System.out.println("Serving encrypted file: " + decodedFilename + " with Content-Type: " + mimeType + " (messageType=" + message.getMessageType() + ")");
                }

                // Проверка Content-Length
                long contentLength = resource.contentLength();
                System.out.println("Serving encrypted file: " + decodedFilename + ", Content-Length: " + contentLength);
                if (contentLength <= 0) {
                    System.err.println("Warning: Content-Length is 0 or negative for encrypted file: " + decodedFilename);
                }

                // Устанавливаем заголовки
                return ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(mimeType))
                        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + resource.getFilename() + "\"")
                        .header(HttpHeaders.CONTENT_LENGTH, String.valueOf(contentLength))
                        .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                        .header(HttpHeaders.CONNECTION, "keep-alive")
                        .body(resource);
            } else {
                System.out.println("Encrypted file not found: " + decodedFilename);
                return ResponseEntity.status(404).body(null);
            }
        } catch (Exception e) {
            System.err.println("Error downloading encrypted file: " + e.getMessage());
            e.printStackTrace();
            return ResponseEntity.status(500).body(null);
        }
    }

    /**
     * Сведения о файле без самого файла: имя, вес, вид. Переписке нужно
     * показать карточку вложения — «1.3 MB · PDF», — а тянуть ради веса
     * весь файл расточительно, да и Content-Length через прокси до
     * браузера не доходит.
     */
    @GetMapping({"/info/{filename:.+}", "/download/info/{filename:.+}"})
    public ResponseEntity<java.util.Map<String, Object>> fileInfo(@PathVariable String filename) {
        return сведения(com.example.unl_pos12.service.StoragePaths.uploads(), filename);
    }

    /** То же, но для секретных переписок: файлы там лежат отдельно. */
    @GetMapping({"/info/encrypted/{filename:.+}", "/download/info/encrypted/{filename:.+}"})
    public ResponseEntity<java.util.Map<String, Object>> encryptedFileInfo(@PathVariable String filename) {
        return сведения(com.example.unl_pos12.service.StoragePaths.encrypted(), filename);
    }

    private ResponseEntity<java.util.Map<String, Object>> сведения(Path где, String filename) {
        try {
            String имя = URLDecoder.decode(filename, StandardCharsets.UTF_8.toString());
            Path путь = где.resolve(имя).normalize();
            if (!путь.startsWith(где) || !Files.exists(путь) || !Files.isReadable(путь)) {
                return ResponseEntity.status(404).body(null);
            }
            java.util.Map<String, Object> ответ = new java.util.HashMap<>();
            ответ.put("name", имя);
            ответ.put("size", Files.size(путь));
            String вид = Files.probeContentType(путь);
            ответ.put("contentType", вид != null ? вид : determineMimeType(имя));
            return ResponseEntity.ok(ответ);
        } catch (Exception e) {
            System.err.println("Не вышло рассказать о файле " + filename + ": " + e.getMessage());
            return ResponseEntity.status(500).body(null);
        }
    }

    private String determineMimeType(String fileName) {
        String extension = fileName.substring(fileName.lastIndexOf(".") + 1).toLowerCase();
        switch (extension) {
            // Изображения
            case "jpg":
            case "jpeg":
                return "image/jpeg";
            case "png":
                return "image/png";
            case "gif":
                return "image/gif";
            case "bmp":
                return "image/bmp";
            case "webp":
                return "image/webp";
            case "tiff":
            case "tif":
                return "image/tiff";
            case "svg":
                return "image/svg+xml";
            case "ico":
                return "image/x-icon";

            // Видео
            case "mp4":
                return "video/mp4";
            case "mpeg":
            case "mpg":
                return "video/mpeg";
            case "mov":
                return "video/quicktime";
            case "avi":
                return "video/x-msvideo";
            case "wmv":
                return "video/x-ms-wmv";
            case "flv":
                return "video/x-flv";
            case "webm":
                return "video/webm";
            case "mkv":
                return "video/x-matroska";
            case "3gp":
                return "video/3gpp";

            // Аудио
            case "mp3":
                return "audio/mpeg";
            case "wav":
                return "audio/wav";
            case "ogg":
                return "audio/ogg";
            case "aac":
                return "audio/aac";
            case "flac":
                return "audio/flac";
            case "m4a":
                return "audio/mp4";
            case "wma":
                return "audio/x-ms-wma";

            // Документы
            case "pdf":
                return "application/pdf";
            case "doc":
                return "application/msword";
            case "docx":
                return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "xls":
                return "application/vnd.ms-excel";
            case "xlsx":
                return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "ppt":
                return "application/vnd.ms-powerpoint";
            case "pptx":
                return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            case "odt":
                return "application/vnd.oasis.opendocument.text";
            case "ods":
                return "application/vnd.oasis.opendocument.spreadsheet";
            case "odp":
                return "application/vnd.oasis.opendocument.presentation";
            case "rtf":
                return "application/rtf";

            // Архивы
            case "zip":
                return "application/zip";
            case "rar":
                return "application/x-rar-compressed";
            case "7z":
                return "application/x-7z-compressed";
            case "tar":
                return "application/x-tar";
            case "gz":
                return "application/gzip";
            case "bz2":
                return "application/x-bzip2";

            // Текст и код
            case "txt":
                return "text/plain";
            case "csv":
                return "text/csv";
            case "html":
            case "htm":
                return "text/html";
            case "css":
                return "text/css";
            case "js":
                return "application/javascript";
            case "json":
                return "application/json";
            case "xml":
                return "application/xml";
            case "md":
                return "text/markdown";
            case "py":
                return "text/x-python";
            case "java":
                return "text/x-java-source";
            case "c":
                return "text/x-c";
            case "cpp":
                return "text/x-c++src";
            case "sh":
                return "application/x-sh";

            // Другие
            case "epub":
                return "application/epub+zip";
            case "mobi":
                return "application/x-mobipocket-ebook";
            case "ttf":
                return "font/ttf";
            case "woff":
                return "font/woff";
            case "woff2":
                return "font/woff2";
            case "exe":
                return "application/x-msdownload";
            case "dmg":
                return "application/x-apple-diskimage";
            case "iso":
                return "application/x-iso9660-image";

            default:
                return "application/octet-stream";
        }
    }
}
