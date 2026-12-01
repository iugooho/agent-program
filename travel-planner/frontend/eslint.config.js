import js from '@eslint/js'
import pluginVue from 'eslint-plugin-vue'
import tseslint from 'typescript-eslint'

export default [
  {
    ignores: ['dist/**', 'node_modules/**', 'coverage/**']
  },
  js.configs.recommended,
  ...tseslint.configs.recommended,
  ...pluginVue.configs['flat/recommended'],
  {
    files: ['**/*.{ts,vue}'],
    languageOptions: {
      ecmaVersion: 2022,
      sourceType: 'module'
    },
    rules: {
      'vue/multi-word-component-names': 'off',
      '@typescript-eslint/no-unused-vars': ['warn', { argsIgnorePattern: '^_' }],
      // 换行位置归 Prettier 管（npm run format），这两条 vue 规则只决定换行，
      // 开着会和 Prettier 的输出互相打架、每次格式化后又冒出一堆 warning。
      'vue/max-attributes-per-line': 'off',
      'vue/singleline-html-element-content-newline': 'off',
      'vue/multiline-html-element-content-newline': 'off',
      'vue/html-closing-bracket-newline': 'off',
      'vue/html-indent': 'off',
      'vue/html-self-closing': 'off',
      // 纯文本导出（features/planner/export.ts）用全角空格 U+3000 做层级缩进，
      // 那是正文内容不是排版瑕疵，模板字符串里要放行；普通字符串仍然检查。
      'no-irregular-whitespace': ['error', { skipTemplates: true }]
    }
  },
  {
    // 让 ESLint 能用 TypeScript 解析器读 <script setup lang="ts"> 里的类型语法
    files: ['**/*.vue'],
    languageOptions: {
      parserOptions: {
        parser: tseslint.parser,
        extraFileExtensions: ['.vue'],
        sourceType: 'module'
      }
    }
  }
]
