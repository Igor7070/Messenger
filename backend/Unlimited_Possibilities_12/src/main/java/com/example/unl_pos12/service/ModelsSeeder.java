package com.example.unl_pos12.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Модели перевода и распознавания речи переезжают на том.
 *
 * Прежде они лежали в веб-клиенте (public/models) и публиковались вместе с
 * сайтом: 685 МБ из 736. GitHub Pages перестал укладываться в свой предел
 * времени и бросил собирать сайт вовсе. Теперь модели отдаёт этот сервис, а
 * сюда они переезжают сами: при первом запуске недостающее берётся из
 * репозитория (там лежит исходный набор) и складывается на том. Список
 * файлов — в models-manifest.txt. Самый большой из них — 70 МБ, под
 * пределом raw.githubusercontent в 100 МБ.
 *
 * Качаем в стороннем потоке: запуск сервиса ждать этого не должен.
 */
@Component
public class ModelsSeeder implements ApplicationRunner {

    private final String источник;

    public ModelsSeeder(@Value("${models.source:https://raw.githubusercontent.com/Igor7070/Messenger/master/client_react/up12-messenger/models/}") String источник) {
        this.источник = источник.endsWith("/") ? источник : источник + "/";
    }

    @Override
    public void run(ApplicationArguments args) {
        Thread гонец = new Thread(this::перевезти, "models-seeder");
        гонец.setDaemon(true);
        гонец.start();
    }

    private void перевезти() {
        List<String> файлы = список();
        if (файлы.isEmpty()) {
            System.out.println("Модели: список пуст, перевозить нечего");
            return;
        }
        Path корень = StoragePaths.models();
        int взято = 0, было = 0, мимо = 0;
        for (String имя : файлы) {
            Path куда = корень.resolve(имя).normalize();
            try {
                if (Files.exists(куда) && Files.size(куда) > 0) {
                    было++;
                    continue;
                }
                Files.createDirectories(куда.getParent());
                if (скачать(источник + имя, куда)) {
                    взято++;
                    System.out.println("Модели: привезли " + имя + " (" + Files.size(куда) + " байт)");
                } else {
                    мимо++;
                }
            } catch (Exception e) {
                мимо++;
                System.err.println("Модели: не вышло с " + имя + ": " + e.getMessage());
            }
        }
        System.out.println("Модели: на месте " + было + ", привезли " + взято + ", не вышло " + мимо);
    }

    private boolean скачать(String адрес, Path куда) throws Exception {
        HttpURLConnection связь = (HttpURLConnection) new URL(адрес).openConnection();
        связь.setConnectTimeout(20000);
        связь.setReadTimeout(120000);
        связь.setInstanceFollowRedirects(true);
        try {
            if (связь.getResponseCode() != 200) {
                System.err.println("Модели: " + адрес + " отвечает " + связь.getResponseCode());
                return false;
            }
            Path временный = куда.resolveSibling(куда.getFileName() + ".part");
            try (InputStream поток = связь.getInputStream()) {
                Files.copy(поток, временный, StandardCopyOption.REPLACE_EXISTING);
            }
            Files.move(временный, куда, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } finally {
            связь.disconnect();
        }
    }

    private List<String> список() {
        List<String> строки = new ArrayList<>();
        try (InputStream поток = new ClassPathResource("models-manifest.txt").getInputStream();
             BufferedReader чтец = new BufferedReader(new InputStreamReader(поток, StandardCharsets.UTF_8))) {
            String строка;
            while ((строка = чтец.readLine()) != null) {
                строка = строка.trim();
                if (!строка.isEmpty() && !строка.startsWith("#")) строки.add(строка);
            }
        } catch (Exception e) {
            System.err.println("Модели: список не прочитать: " + e.getMessage());
        }
        return строки;
    }
}
