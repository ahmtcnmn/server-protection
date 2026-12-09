package com.ahmtcnmn.engine.spec;

import java.util.List;

/**
 * Detector koşulu: field alanına (null → ham satır) transforms uygulanır, patterns'ten biri eşleşirse koşul sağlanır.
 * Bir detector'ın bütün koşulları aynı satırda sağlanmalıdır (ör. method POST ve url /wp-admin/admin-ajax.php).
 */
public record ConditionSpec(String field, List<String> transforms, List<String> patterns) {
}
