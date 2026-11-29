import { createApp } from "vue";
import App from "./App.vue";
import "./shared/styles/index.css";
import { setupElementPlus } from "./shared/element/theme";

// Element Plus 与主题层由 setupElementPlus 统一装配：
// 这里不做 app.use(ElementPlus)，避免有人在别处再加一次造成样式顺序漂移。
const app = createApp(App);
setupElementPlus(app);
app.mount("#app");