<template>
  <header>
    <span class="logo" aria-hidden="true"></span>
    小智管理台
  </header>
  <main>
    <RouterView />
  </main>
</template>

<style>
body {
  margin: 0;
  font-family: system-ui, sans-serif;
  color: #182942;
  background: #f4f7fa;
}

header {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 18px 5%;
  font-size: 18px;
  font-weight: 650;
  background: white;
  border-bottom: 1px solid #dfe6ec;
}

.logo {
  display: grid;
  place-items: center;
  width: 32px;
  height: 27px;
  border-radius: 9px;
  background: #173853;
}

.logo::before {
  content: '';
  width: 9px;
  height: 8px;
  border-inline: 3px solid #74ead3;
}

main {
  width: min(90%, 1120px);
  margin: 40px auto;
}
</style>
