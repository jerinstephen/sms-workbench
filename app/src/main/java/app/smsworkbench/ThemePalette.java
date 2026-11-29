package app.smsworkbench;

enum ThemePalette {
    OCEAN("Ocean Blue", 0xFF2563EB, 0xFF06B6D4, 0xFFEFF6FF),
    EMERALD("Emerald Green", 0xFF059669, 0xFF34D399, 0xFFECFDF5),
    MIDNIGHT("Midnight Purple", 0xFF7C3AED, 0xFFA78BFA, 0xFFF5F3FF),
    SUNSET("Sunset Orange", 0xFFEA580C, 0xFFFBBF24, 0xFFFFF7ED),
    ROSE("Workbench Rose", 0xFFE28EB3, 0xFF87C7A2, 0xFFFFF1F2),
    NORDIC("Nordic Teal", 0xFF0F766E, 0xFF2DD4BF, 0xFFF0FDFA),
    MONOCHROME("Monochrome", 0xFF374151, 0xFF9CA3AF, 0xFFF3F4F6),
    AMOLED("AMOLED Black", 0xFF818CF8, 0xFF34D399, 0xFF000000);

    final String label;
    final int primary, secondary, lightBackground;

    ThemePalette(String label, int primary, int secondary, int lightBackground) {
        this.label = label;
        this.primary = primary;
        this.secondary = secondary;
        this.lightBackground = lightBackground;
    }

    static ThemePalette saved(String name) {
        if (name == null) return ROSE;
        return switch (name) {
            case "PINE" -> EMERALD;
            case "LAVENDER" -> MIDNIGHT;
            case "AMBER" -> SUNSET;
            default -> {
                try { yield valueOf(name); }
                catch (IllegalArgumentException invalid) { yield OCEAN; }
            }
        };
    }
}
