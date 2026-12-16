package app.smsworkbench;

record ThemeTokens(int background, int surface, int ink, int muted, int border, int accent,
                   int secondary, int tint, int hero, int onHero, int income, int expense, boolean dark) {
    static final int CARD_RADIUS = 24;
    static final int CHIP_RADIUS = 22;
    static final int GUTTER = 20;
    static final int TOUCH = 48;
    static final int HEADING = 20;

    int debtRed() { return dark ? 0xFFFF8A80 : 0xFFB3261E; }

    int surfaceRaised() {
        if (background == 0xFF000000) return 0xFF1B1920;
        return dark ? 0xFF26222B : 0xFFF2EDF5;
    }

    int chip() {
        if (background == 0xFF000000) return 0xFF221F28;
        return dark ? 0xFF2A2630 : 0xFFEAE4EE;
    }

    int divider() {
        if (background == 0xFF000000) return 0xFF24222A;
        return dark ? 0xFF2C2831 : 0xFFE4DCE8;
    }

    int accentSurface() {
        return accent;
    }

    int textOnAccent() {
        return dark ? 0xFF1A0F14 : accessible(0xFF1A0F14, accent, 4.5);
    }

    int attention() {
        return dark ? accessible(0xFFF2C26B, attentionSurface(), 4.5) : accessible(0xFF9A5B00, attentionSurface(), 4.5);
    }

    int attentionSurface() {
        if (background == 0xFF000000) return 0xFF1D1710;
        return dark ? 0xFF241E17 : 0xFFFFF6E5;
    }

    int attentionBorder() {
        if (background == 0xFF000000) return 0xFF3F311C;
        return dark ? 0xFF4B3B22 : 0xFFE8CA91;
    }

    int lavender() {
        return dark ? 0xFFB79CED : 0xFF6A4BB0;
    }

    static ThemeTokens resolve(ThemePalette palette, String mode, boolean deviceDark, int primary, int secondary) {
        boolean black = "amoled".equals(mode) || palette == ThemePalette.AMOLED;
        boolean night = black || "dark".equals(mode) || ("system".equals(mode) && deviceDark);
        int background = black ? 0xFF000000 : night ? blend(0xFF131216, primary, .05) : palette.lightBackground;
        int surface = black ? 0xFF121116 : night ? blend(0xFF1D1B21, primary, .04) : 0xFFFFFFFF;
        int border = black ? 0xFF24222A : night ? 0xFF2C2831 : 0xFFE4DCE8;
        if (night && !black && palette == ThemePalette.ROSE) {
            background = 0xFF131216;
            surface = 0xFF1D1B21;
        }
        int ink = night ? 0xFFF4EFF3 : 0xFF17141C;
        int accent = accessible(primary, surface, 4.5);
        int tint = blend(surface, accent, night ? .16 : .10);
        accent = accessible(accent, tint, 4.5);
        int hero = blend(0xFF101725, primary, .30);
        int surfaceRaised = black ? 0xFF1B1920 : (night ? 0xFF26222B : 0xFFF2EDF5);
        int chip = black ? 0xFF221F28 : (night ? 0xFF2A2630 : 0xFFEAE4EE);
        int attnSurface = black ? 0xFF1D1710 : (night ? 0xFF241E17 : 0xFFFFF6E5);
        int muted = night ? 0xFFA9A2AF : 0xFF5E5666;
        muted = accessible(muted, surface, 4.5);
        muted = accessible(muted, surfaceRaised, 4.5);
        muted = accessible(muted, chip, 4.5);
        muted = accessible(muted, attnSurface, 4.5);
        muted = accessible(muted, tint, 4.5);
        int ok = accessible(night ? 0xFF7FD1B0 : 0xFF0E7C52, surface, 4.5);
        ok = accessible(ok, surfaceRaised, 4.5);
        int expense = accessible(night ? 0xFFF2C26B : 0xFFB06000, surface, 4.5);
        return new ThemeTokens(background, surface, ink, muted, border, accent,
            accessible(secondary, surface, 3), tint, hero, 0xFFF4EFF3, ok, expense, night);
    }

    static int blend(int a, int b, double fraction) {
        int result = 0xFF000000;
        for (int shift : new int[]{16, 8, 0}) {
            int from = (a >> shift) & 255;
            int to = (b >> shift) & 255;
            result |= (int) Math.round(from + (to - from) * fraction) << shift;
        }
        return result;
    }

    static int accessible(int color, int background, double target) {
        int goal = luminance(background) < .18 ? 0xFFFFFFFF : 0xFF000000;
        int result = color;
        for (int step = 1; contrast(result, background) < target && step <= 20; step++)
            result = blend(color, goal, step / 20.0);
        return result;
    }

    static double contrast(int a, int b) {
        double first = luminance(a);
        double second = luminance(b);
        return (Math.max(first, second) + .05) / (Math.min(first, second) + .05);
    }

    private static double luminance(int color) {
        return .2126 * linear(color >> 16) + .7152 * linear(color >> 8) + .0722 * linear(color);
    }

    private static double linear(int value) {
        double channel = (value & 255) / 255.0;
        return channel <= .04045 ? channel / 12.92 : Math.pow((channel + .055) / 1.055, 2.4);
    }
}
