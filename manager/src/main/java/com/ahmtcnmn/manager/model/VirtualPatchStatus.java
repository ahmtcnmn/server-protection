package com.ahmtcnmn.manager.model;

/**
 * Sanal yama yaşam döngüsü (Madde 17.6): REQUESTED → DRAFT → TESTED → APPROVED → MONITOR → ENFORCE → RETIRED,
 * ya da REJECTED. APPROVED anlık bir durumdur: onaylanan yama hemen monitor modunda dağıtılır.
 */
public enum VirtualPatchStatus { REQUESTED, DRAFT, TESTED, APPROVED, MONITOR, ENFORCE, RETIRED, REJECTED }
