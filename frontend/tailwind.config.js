/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{vue,js,ts,jsx,tsx}'],
  darkMode: 'class',
  theme: {
    extend: {
      colors: {
        // 品牌主色：lujie 藏青
        brand: {
          50: '#f3f7fb',
          100: '#eaf1f8',
          200: '#d3e3ff',
          300: '#a9c6e2',
          400: '#6f96bb',
          500: '#315f92',
          600: '#294f7a',
          700: '#223f61',
          800: '#1a304a',
          900: '#142538',
          950: '#0d1824',
        },
        // 兼容旧 primary-* 类名，直接映射到 brand
        primary: {
          50: '#f3f7fb',
          100: '#eaf1f8',
          200: '#d3e3ff',
          300: '#a9c6e2',
          400: '#6f96bb',
          500: '#315f92',
          600: '#294f7a',
          700: '#223f61',
          800: '#1a304a',
          900: '#142538',
        },
        // 次要强调：低饱和蓝灰
        accent: {
          50: '#f3f7fb',
          100: '#eaf1f8',
          200: '#d3e3ff',
          300: '#a9c6e2',
          400: '#6f96bb',
          500: '#5f86ad',
          600: '#4a7094',
          700: '#3a5c7b',
          800: '#2f4a63',
          900: '#223f55',
          950: '#1a3244',
        },
        // 中性色：stone 暖灰
        neutral: {
          50: '#faf9f8',
          100: '#f4f1ef',
          200: '#e7e5e4',
          300: '#d6d3d1',
          400: '#a8a29e',
          500: '#78716c',
          600: '#57534e',
          700: '#44403c',
          800: '#292524',
          900: '#1c1917',
          950: '#0c0a09',
        },
        // 暗色表面
        surface: {
          DEFAULT: 'var(--color-surface)',
          muted: 'var(--color-surface-muted)',
          elevated: 'var(--color-surface-elevated)',
        },
      },
      fontFamily: {
        sans: [
          'Inter',
          '-apple-system',
          'BlinkMacSystemFont',
          '"Segoe UI"',
          'Roboto',
          '"PingFang SC"',
          '"Microsoft YaHei"',
          '"Noto Sans"',
          'sans-serif',
        ],
        serif: ['"Noto Serif SC"', '"Songti SC"', '"STSong"', 'serif'],
        mono: ['"JetBrains Mono"', 'ui-monospace', 'SFMono-Regular', 'Menlo', 'monospace'],
      },
      borderRadius: {
        sm: '6px',
        DEFAULT: '8px',
        md: '8px',
        lg: '10px',
        xl: '14px',
        '2xl': '18px',
      },
      boxShadow: {
        // 暖色轻阴影，贴近 lujie 的细边框观感
        card: '0 1px 2px 0 rgba(41, 37, 36, 0.04)',
        'card-hover': '0 4px 12px -2px rgba(41, 37, 36, 0.08), 0 2px 4px -1px rgba(41, 37, 36, 0.04)',
        pop: '0 8px 24px -4px rgba(41, 37, 36, 0.10), 0 4px 8px -2px rgba(41, 37, 36, 0.05)',
        overlay: '0 20px 48px -12px rgba(41, 37, 36, 0.18), 0 8px 16px -4px rgba(41, 37, 36, 0.08)',
        glow: '0 0 0 1px rgba(49, 95, 146, 0.18), 0 4px 16px -4px rgba(49, 95, 146, 0.22)',
      },
      transitionTimingFunction: {
        'out-quint': 'cubic-bezier(0.22, 1, 0.36, 1)',
      },
      keyframes: {
        'fade-in': {
          '0%': { opacity: '0' },
          '100%': { opacity: '1' },
        },
        'slide-up': {
          '0%': { opacity: '0', transform: 'translateY(8px)' },
          '100%': { opacity: '1', transform: 'translateY(0)' },
        },
        shimmer: {
          '0%': { backgroundPosition: '-200% 0' },
          '100%': { backgroundPosition: '200% 0' },
        },
      },
      animation: {
        'fade-in': 'fade-in 200ms ease-out',
        'slide-up': 'slide-up 240ms cubic-bezier(0.22, 1, 0.36, 1)',
        shimmer: 'shimmer 1.6s linear infinite',
      },
      backgroundImage: {
        'brand-gradient': 'linear-gradient(135deg, #315f92 0%, #4b7399 100%)',
        'brand-radial': 'radial-gradient(circle at 30% 20%, rgba(49, 95, 146, 0.14), transparent 60%)',
        'mesh': 'linear-gradient(rgba(49, 95, 146, 0.06) 1px, transparent 1px), linear-gradient(90deg, rgba(49, 95, 146, 0.06) 1px, transparent 1px)',
      },
    },
  },
  plugins: [],
}
