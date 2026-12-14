package com.ahmtcnmn.manager.service.VirtualPatch;

/** Testlerin paket içi yardımcılara erişimi. */
public final class VirtualPatchTestAccess {

    private VirtualPatchTestAccess() {}

    public static String withMode(String yaml, String mode) {
        return VirtualPatchService.withMode(yaml, mode);
    }
}
