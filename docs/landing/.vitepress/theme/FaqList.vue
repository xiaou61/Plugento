<script setup lang="ts">
import { faqs } from '../../faq.mts'
</script>

<template>
  <div class="plugento-faq">
    <details v-for="item in faqs" :key="item.q">
      <summary>{{ item.q }}</summary>
      <p>{{ item.a }}</p>
    </details>
  </div>
</template>
