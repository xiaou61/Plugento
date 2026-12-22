import js from '@eslint/js';
import reactHooks from 'eslint-plugin-react-hooks';
import globals from 'globals';
import tseslint from 'typescript-eslint';

const uiBoundaryPaths = [
  { name: 'antd', message: '业务应用只从 @plugento/ui 导入 UI 组件' },
  { name: '@ant-design/x', message: '业务应用只从 @plugento/ui 导入 UI 组件' },
  { name: '@ant-design/pro-components', message: '业务应用只从 @plugento/ui 导入 UI 组件' },
];

export default tseslint.config(
  {
    ignores: [
      '**/node_modules/**',
      '**/dist/**',
      'e2e/**',
      'gateway/internal/web/dist/**',
      '.tmp/**',
      'pnpm-lock.yaml',
    ],
  },
  js.configs.recommended,
  ...tseslint.configs.recommended,
  {
    files: ['**/*.{ts,tsx}'],
    languageOptions: {
      globals: { ...globals.browser, ...globals.es2022 },
      parserOptions: { ecmaFeatures: { jsx: true } },
    },
    plugins: { 'react-hooks': reactHooks },
    rules: {
      'react-hooks/rules-of-hooks': 'error',
      'react-hooks/exhaustive-deps': 'warn',
      '@typescript-eslint/no-unused-vars': [
        'warn',
        { argsIgnorePattern: '^_', varsIgnorePattern: '^_', caughtErrors: 'none' },
      ],
      '@typescript-eslint/no-explicit-any': 'warn',
    },
  },
  {
    files: [
      'apps/**/*.{ts,tsx}',
      'packages/ui/**/*.{ts,tsx}',
      'packages/gateway-admin/**/*.{ts,tsx}',
      'packages/plugin-ui/**/*.{ts,tsx}',
      'packages/app-kit/**/*.{ts,tsx}',
      'packages/core/**/*.{ts,tsx}',
    ],
    ignores: ['packages/ui/**'],
    rules: {
      'no-restricted-imports': ['error', { paths: uiBoundaryPaths }],
    },
  },
  {
    files: ['packages/core/**/*.{ts,tsx}'],
    rules: {
      'no-restricted-imports': [
        'error',
        {
          paths: [
            ...uiBoundaryPaths,
            { name: 'react', message: '@plugento/core 保持框架无关，不依赖 React' },
            { name: 'react-dom', message: '@plugento/core 保持框架无关，不依赖 React' },
          ],
        },
      ],
    },
  },
  {
    files: ['**/*.test.{ts,tsx}', 'vitest.setup.ts'],
    languageOptions: { globals: { ...globals.node } },
  },
  {
    files: ['**/*.config.{js,ts}', 'eslint.config.js', 'scripts/**/*.{js,mjs}'],
    languageOptions: { globals: { ...globals.node } },
  },
);
