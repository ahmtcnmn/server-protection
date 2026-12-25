package com.ahmtcnmn.engine.spec;

import java.time.Duration;

/**
 * Leaky bucket (Madde 5a): kuralın her eşleşmesi IP başına kovayı 1 doldurur, kova her leakspeed sürede 1 boşalır;
 * seviye capacity'yi aşınca taşar ve yalnız o an tek olay üretilir (Agent'ta sayılır, Manager'a normal trafik gitmez).
 * distinct: bu alanın aynı değeri kova boşalana kadar tekrar sayılmaz (ör. url: sayfayı yenileyen kullanıcı dolmaz);
 * null → her eşleşme sayılır. blackhole: taşan kova bu süre boyunca yeniden taşmaz (aynı IP için olay yağmuru olmasın).
 */
public record BucketSpec(int capacity, Duration leakspeed, String distinct, Duration blackhole) {
}
