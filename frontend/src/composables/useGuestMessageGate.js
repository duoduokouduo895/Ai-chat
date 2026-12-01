import { useRouter } from 'vue-router';
import { alertDialog, notify } from '@/services/feedback.mjs';
import authSessionService, { getAuthReadyPromise } from '@/services/authSessionService.js';
import {
  getGuestMessageCount,
  incrementGuestMessageCount,
  isGuest,
  isLoggedIn
} from '@/services/sessionStore.mjs';

export function useGuestMessageGate() {
  const router = useRouter();

  const redirectToLogin = () => {
    authSessionService.clearSession();
    router.push('/login').catch(() => {
      window.location.href = '/login';
    });
  };

  const canSendMessage = async (knowledgeBaseIds = []) => {
    const ready = await getAuthReadyPromise();
    if (!ready || !isLoggedIn()) return false;

    if (!isGuest()) {
      return true;
    }

    if (knowledgeBaseIds?.length > 0) {
      notify.warning('游客模式下无法使用知识库系统，请登录以继续使用。');
      return false;
    }

    const guestMessageCount = getGuestMessageCount();
    if (guestMessageCount >= 2) {
      alertDialog({
        title: '游客体验已结束',
        message: '体验次数已用尽，请创建账户或登录后继续使用。',
        confirmText: '前往登录',
        dismissible: false
      }).then(redirectToLogin);
      return false;
    }

    const nextCount = incrementGuestMessageCount();
    if (nextCount < 2) {
      notify.info(`游客模式还可以发送 ${2 - nextCount} 条消息。`);
    }
    return true;
  };

  return {
    canSendMessage
  };
}
