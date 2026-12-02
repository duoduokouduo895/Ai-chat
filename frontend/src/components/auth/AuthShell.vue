<template>
  <main
    ref="shellRoot"
    class="auth-shell"
    :class="{ 'is-intro-held': introHeld, 'is-intro-revealing': introRevealing }"
    :inert="introBlocked || undefined"
    :aria-hidden="introBlocked || undefined"
    :data-intro-phase="introVisible ? introPhase : undefined"
    tabindex="-1"
  >
    <div class="auth-stage">
      <section class="auth-panel" data-intro="frame" :aria-labelledby="titleId">
        <span class="wire-trace wire-trace--tl mono-num" aria-hidden="true">
          <DecryptText text="+== 0A8" />
        </span>
        <span class="wire-trace wire-trace--tr mono-num" aria-hidden="true">
          <DecryptText text="942? ==+" />
        </span>
        <span class="wire-trace wire-trace--bl mono-num" aria-hidden="true">
          <DecryptText text="+-- ::" />
        </span>
        <span class="wire-trace wire-trace--br mono-num" aria-hidden="true">
          <DecryptText text="// TK --+" />
        </span>
        <span class="wire-rail wire-rail--left mono-num" aria-hidden="true">| : |</span>
        <span class="wire-rail wire-rail--right mono-num" aria-hidden="true">| - |</span>

        <header class="auth-brand">
          <span class="brand-mark" data-intro="nav" data-intro-text="TK" aria-hidden="true">TK</span>
          <div>
            <p class="brand-kicker mono-num" data-intro="title" data-intro-text="TeamKB">
              <DecryptText text="TeamKB" />
            </p>
            <h1 :id="titleId" data-intro="title" :data-intro-text="title">
              <DecryptText :text="title" />
            </h1>
          </div>
        </header>

        <p v-if="description" class="auth-description">{{ description }}</p>
        <slot />
      </section>

      <button
        v-if="enableIntro"
        class="auth-intro-replay"
        type="button"
        @click="replayIntro"
      >
        重播开场 <span class="mono-num" aria-hidden="true">↗</span>
      </button>
    </div>
  </main>

  <AsciiIntro
    v-if="introVisible"
    :key="introRun"
    :get-layout="collectIntroLayout"
    @phase="introPhase = $event"
    @reveal-start="startReveal"
    @complete="finishIntro"
  />
</template>

<script setup>
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, onMounted, ref } from 'vue';
import DecryptText from '../intro/DecryptText.vue';
import { introSession } from '../intro/introModel.mjs';
import { provideIntroReveal } from '../intro/introReveal.mjs';

const props = defineProps({
  titleId: { type: String, required: true },
  title: { type: String, required: true },
  description: { type: String, default: '' },
  enableIntro: { type: Boolean, default: false }
});

let readIntroLayout = null;
const loadIntro = () => Promise.all([
  import('../intro/AsciiIntro.vue'),
  import('../intro/workspaceRaster.mjs')
]).then(([component, raster]) => {
  readIntroLayout = raster.readIntroLayout;
  return component.default;
});

const AsciiIntro = defineAsyncComponent({
  loader: loadIntro,
  timeout: 4000,
  onError(error, retry, fail) {
    console.error('Intro failed to load on auth page, skipping it:', error);
    fail();
    finishIntro();
  }
});

const reducedMotion = () => (
  typeof window !== 'undefined'
  && window.matchMedia('(prefers-reduced-motion: reduce)').matches
);

const shellRoot = ref(null);
const introVisible = ref(props.enableIntro && introSession.shouldPlay(reducedMotion()));
const introBlocked = ref(introVisible.value);
const shellRevealed = ref(!introVisible.value);
const decrypting = ref(false);
const introPhase = ref('idle');
const introRun = ref(0);
const introPaused = ref(false);
let replayFocus = null;

provideIntroReveal({
  decrypting: computed(() => decrypting.value),
  paused: computed(() => introPaused.value)
});

const collectIntroLayout = (rect) => readIntroLayout?.(shellRoot.value, rect) ?? [];
const introHeld = computed(() => introVisible.value && !shellRevealed.value);
const introRevealing = computed(() => introVisible.value && shellRevealed.value);

const startReveal = () => {
  shellRevealed.value = true;
  decrypting.value = true;
};

const finishIntro = async () => {
  decrypting.value = false;
  introPaused.value = false;
  shellRevealed.value = true;
  introBlocked.value = false;
  introSession.finish();
  introVisible.value = false;
  introPhase.value = 'done';
  await nextTick();
  if (replayFocus?.isConnected) {
    replayFocus.focus({ preventScroll: true });
    replayFocus = null;
    return;
  }
  shellRoot.value?.focus({ preventScroll: true });
};

const replayIntro = () => {
  if (!props.enableIntro || introVisible.value || reducedMotion()) return;
  replayFocus = document.activeElement;
  introRun.value += 1;
  introBlocked.value = true;
  shellRevealed.value = false;
  decrypting.value = false;
  introPhase.value = 'idle';
  introVisible.value = true;
};

const syncIntroPause = () => {
  introPaused.value = Boolean(introVisible.value && document.hidden);
};

onMounted(() => {
  document.addEventListener('visibilitychange', syncIntroPause);
});

onBeforeUnmount(() => {
  document.removeEventListener('visibilitychange', syncIntroPause);
});
</script>

<style scoped>
.auth-shell {
  background: var(--canvas);
  color: var(--text-primary);
  display: grid;
  font-family: var(--font-family);
  min-height: 100dvh;
  padding: 24px 16px;
  place-items: center;
}

.auth-shell:focus {
  outline: none;
}

.auth-shell.is-intro-held {
  opacity: 0;
  transition: none;
}

.auth-shell.is-intro-revealing {
  opacity: 1;
  transition: opacity 700ms cubic-bezier(1, 0.02, 0.37, 0.97);
}

.auth-stage {
  align-items: center;
  display: flex;
  flex-direction: column;
  gap: 14px;
  width: min(100%, 392px);
}

.auth-panel {
  align-self: stretch;
  background: var(--surface-2);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  padding: 30px 24px 26px;
  position: relative;
}

/* 字符粘在线框边缘的留痕装饰（呼应 AsciiIntro 粒子落入线框的视觉延续） */
.wire-trace {
  background: var(--canvas);
  color: var(--text-muted);
  font-size: 10px;
  letter-spacing: 0.14em;
  line-height: 1;
  opacity: 0.62;
  padding: 0 6px;
  pointer-events: none;
  position: absolute;
  user-select: none;
}

.wire-trace--tl {
  left: 14px;
  top: -5px;
}

.wire-trace--tr {
  right: 14px;
  top: -5px;
}

.wire-trace--bl {
  bottom: -5px;
  left: 14px;
}

.wire-trace--br {
  bottom: -5px;
  right: 14px;
}

.wire-rail {
  color: var(--text-muted);
  font-size: 10px;
  letter-spacing: 0.24em;
  opacity: 0.36;
  pointer-events: none;
  position: absolute;
  top: 50%;
  user-select: none;
  writing-mode: vertical-rl;
}

.wire-rail--left {
  left: -13px;
  transform: translateY(-50%);
}

.wire-rail--right {
  right: -13px;
  transform: translateY(-50%);
}

.auth-brand {
  align-items: center;
  display: flex;
  gap: 11px;
  margin-bottom: 22px;
}

.brand-mark {
  align-items: center;
  background: var(--accent);
  border-radius: var(--radius-sm);
  color: var(--text-on-accent);
  display: inline-flex;
  flex: 0 0 34px;
  font-family: var(--font-mono);
  font-size: 12px;
  font-weight: 700;
  height: 34px;
  justify-content: center;
  letter-spacing: 0.04em;
}

.auth-brand p,
.auth-brand h1 {
  margin: 0;
}

.brand-kicker {
  color: var(--text-muted);
  font-size: 11px;
  font-weight: 600;
}

.auth-brand h1 {
  color: var(--text-strong);
  font-size: 19px;
  font-weight: 600;
  letter-spacing: -0.02em;
  margin-top: 2px;
}

.auth-description {
  color: var(--text-secondary);
  font-size: var(--font-size-sm);
  line-height: 1.6;
  margin: 0 0 18px;
}

.auth-intro-replay {
  background: transparent;
  border: 0;
  border-radius: var(--radius-xs);
  color: var(--text-muted);
  cursor: pointer;
  font: 12px var(--font-mono);
  letter-spacing: 0.04em;
  padding: 6px 10px;
  transition: color var(--transition-fast);
}

.auth-intro-replay:hover {
  color: var(--text-primary);
}

.auth-intro-replay:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

@media (max-width: 480px) {
  .wire-rail {
    display: none;
  }
}
</style>
