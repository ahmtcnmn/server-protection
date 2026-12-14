package com.ahmtcnmn.engine.spec;

import java.time.LocalDate;
import java.util.List;

/**
 * Kuralın kökeni (detector'da isteğe bağlı; sanal yamada zorunlu ve cve ya da source içermeli).
 * cve: ilgili zafiyetler; source: duyuru/kavram kanıtı bağlantısı; createdBy: kuralı kim yazdı;
 * approvedBy: kuralı onaylayan kullanıcı; createdAt: oluşturma tarihi.
 */
public record MetaSpec(List<String> cve, String source, CreatedBy createdBy, String approvedBy, LocalDate createdAt) {

    public enum CreatedBy {
        /** Kullanıcı elle yazdı. */
        MANUAL,
        /** Kullanıcı bir yapay zekâ asistanına yazdırıp panele yapıştırdı (test dönemi). */
        AI_MANUAL,
        /** Manager bir LLM API'siyle kendisi üretti (son sürüm). */
        AI_API
    }
}
