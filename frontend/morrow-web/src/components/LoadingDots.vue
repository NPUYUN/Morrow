<template>
  <span class="loading-dots" aria-hidden="true"> <i></i><i></i><i></i> </span>
</template>

<style scoped>
.loading-dots {
  display: inline-flex;
  align-items: flex-end;
  gap: 6px;
  color: #b73c08;
}
.loading-dots i {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: currentColor;
  animation: loading-dot 1.05s ease-in-out infinite;
}
.loading-dots i:nth-child(2) {
  animation-delay: 130ms;
  opacity: 0.8;
}
.loading-dots i:nth-child(3) {
  animation-delay: 260ms;
  opacity: 0.6;
}
@keyframes loading-dot {
  0%,
  55%,
  100% {
    transform: translateY(0) scaleY(1);
  }
  14% {
    transform: translateY(-7px);
  }
  36% {
    transform: translateY(1px) scaleY(0.82);
  }
}
@media (prefers-reduced-motion: reduce) {
  .loading-dots i {
    animation: none;
  }
}
</style>
