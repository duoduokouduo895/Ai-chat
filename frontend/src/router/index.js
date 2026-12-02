import { createRouter, createWebHistory } from 'vue-router';
import { userApiService } from '../services/userApi.js';
import guestSessionService from '../services/guestSessionService.js';
import authSessionService, { getAuthReadyPromise } from '../services/authSessionService.js';
import { isGuest } from '../services/sessionStore.mjs';

const MarketingPlatform = () => import('../components/layout/MarketingPlatform.vue');
const Login = () => import('../components/login/Login.vue');
const Register = () => import('../components/login/Register.vue');

const routes = [
  {
    path: '/',
    name: 'Home',
    component: MarketingPlatform,
    meta: { requiresAuth: true }
  },
  {
    path: '/login',
    name: 'Login',
    component: Login
  },
  {
    path: '/register',
    name: 'Register',
    component: Register
  }
];

const router = createRouter({
  history: createWebHistory(),
  routes
});

router.beforeEach(async (to, from, next) => {
  const isLoggedIn = userApiService.isLoggedIn();

  console.log(`Route guard: from=${from.path} to=${to.path} isLoggedIn=${isLoggedIn}`);

  if (to.meta.requiresAuth) {
    if (isLoggedIn) {
      next();
      return;
    }

    if (to.path === '/') {
      const policy = await userApiService.getAuthPolicy();
      if (!policy.guestLoginEnabled) {
        next('/login');
        return;
      }
      // 启动认证 Promise 门禁，供后续 API / 额度检查使用
      getAuthReadyPromise();
      MarketingPlatform().catch(() => {});
      userApiService.loginGuest().then((result) => {
        if (!result.success && !result.aborted) {
          console.error('Guest login failed:', result.message);
          router.push('/login').catch(() => {});
        }
      });
      // 立即放行挂载，让 router.isReady() 尽快 resolve 并移除 startup-shell 骨架屏
      next();
      return;
    }

    next('/login');
    return;
  }

  if (to.name === 'Register') {
    const policy = await userApiService.getAuthPolicy();
    if (!policy.publicRegistrationEnabled) {
      next('/login');
      return;
    }
  }

  if (to.name === 'Login' || to.name === 'Register') {
    const hasGuestSession = isGuest();

    if (isLoggedIn && !hasGuestSession) {
      next('/');
      return;
    }

    if (hasGuestSession && to.name === 'Register') {
      // 注册页会使用当前游客 Token 升级同一账户，不能在路由阶段清理它。
      next();
      return;
    }

    // Cancel pending guest authentication as well as an existing guest session.
    authSessionService.clearSession();
    guestSessionService.clearGuestSession();

    next();
    return;
  }

  next();
});

export default router;
