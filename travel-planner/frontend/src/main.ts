import { createApp } from 'vue'
import { createPinia } from 'pinia'

import App from './App.vue'
import router from './router'
import { installTelemetry } from './telemetry/track'
import './assets/main.css'

installTelemetry()

createApp(App).use(createPinia()).use(router).mount('#app')
