import DefaultTheme from 'vitepress/theme'
import type { Theme } from 'vitepress'
import FaqList from './FaqList.vue'
import './custom.css'

export default {
  extends: DefaultTheme,
  enhanceApp({ app }) {
    app.component('FaqList', FaqList)
  },
} satisfies Theme
