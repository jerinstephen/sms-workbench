package app.smsworkbench;

record ThemeTokens(int background, int surface, int ink, int muted, int border, int accent,
                   int secondary, int tint, int hero, int onHero, int income, int expense, boolean dark) {
    static final int CARD_RADIUS = 20;
    static final int GUTTER = 16;
    static final int TOUCH = 48;
    static final int HEADING = 20;

    static ThemeTokens resolve(ThemePalette palette, String mode, boolean deviceDark, int primary, int secondary) {
        boolean black = "amoled".equals(mode) || palette == ThemePalette.AMOLED;
        boolean night = black || "dark".equals(mode) || ("system".equals(mode) && deviceDark);
        int background = black ? 0xFF000000 : night ? blend(0xFF101318, primary, .07) : palette.lightBackground;
        int surface = night ? blend(0xFF171B22, primary, .07) : 0xFFFFFFFF;
        if (night && !black && palette == ThemePalette.ROSE) {
            background = 0xFF15171B;
            surface = 0xFF1F2228;
        }
        int ink = night ? 0xFFF5F7FC : 0xFF121B2B;
        int accent = accessible(primary, surface, 4.5);
        int tint = blend(surface, accent, night ? .16 : .09);
        accent = accessible(accent, tint, 4.5);
        int hero = blend(0xFF101725, primary, .33);
        return new ThemeTokens(background, surface, ink, accessible(night ? 0xFFBBC3D1 : 0xFF465367, tint, 4.5),
            blend(surface, ink, .32), accent, accessible(secondary, surface, 3), tint, hero, 0xFFF5F7FC,
            night ? 0xFF78E1AC : 0xFF087244, night ? 0xFFFFA6A6 : 0xFFAB252D, night);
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
