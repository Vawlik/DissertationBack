package org.example;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

public class HashPasswords {
    public static void main(String[] args) {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

        String adminHash = encoder.encode("admin");
        String userHash = encoder.encode("user");

        System.out.println("=== КОПИРУЙ ЭТИ SQL ЗАПРОСЫ ===");
        System.out.println("UPDATE users SET password = '" + adminHash + "' WHERE username = 'admin';");
        System.out.println("UPDATE users SET password = '" + userHash + "' WHERE username = 'user';");
        System.out.println("=== КОНЕЦ SQL ===");

        System.out.println("\n=== ПРОВЕРКА ===");
        System.out.println("admin/admin совпадает: " + encoder.matches("admin", adminHash));
        System.out.println("user/user совпадает: " + encoder.matches("user", userHash));
    }
}