package com.ahmtcnmn.agent.service;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Manager'a giden event'te hassas anahtarların değerlerini *** yapar (Madde 17.2b, KVKK). POST gövdesi loglanınca
 * parola, kart numarası gibi değerler log satırına girer; disk logu ham kalır, Manager'a ve panele maskeli hali gider.
 * Tanınan biçimler: form/query (password=x), JSON ("password":"x", nginx escape=json ile \"password\":\"x\").
 * Anahtar adın içinde geçmesi yeter (new_password, card_number); fazladan maskelemek eksik maskelemekten iyidir.
 */
@Component
public class SensitiveDataMasker {

    private final Pattern pattern;

    public SensitiveDataMasker(@Value("${agent.mask-keys:password,passwd,pass,pwd,token,secret,card,cvv,cvc,iban,tckn}") List<String> keys) {
        String alternatives = keys.stream().map(String::trim).filter(k -> !k.isEmpty()).map(Pattern::quote)
                .collect(Collectors.joining("|"));
        // (anahtar)(isteğe bağlı kapanan tırnak)(= ya da :)(isteğe bağlı açılan tırnak) değer
        this.pattern = Pattern.compile("(?i)((?:" + alternatives + ")[\\w.\\-\\[\\]]{0,40}+(?:\\\\?[\"'])?\\s{0,5}+[=:]\\s{0,5}+(?:\\\\?[\"'])?)"
                + "([^&\\s\"'\\\\,;}]++)");
    }

    public String mask(String text) {
        return text == null ? null : pattern.matcher(text).replaceAll("$1***");
    }
}
