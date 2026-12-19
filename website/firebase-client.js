import { initializeApp } from 'https://www.gstatic.com/firebasejs/11.6.1/firebase-app.js';
import { getAnalytics, isSupported } from 'https://www.gstatic.com/firebasejs/11.6.1/firebase-analytics.js';

const firebaseConfig = {
  apiKey: 'AIzaSyDEaDp4oAgKvNxHhhV2gY3HYdYqSn_EmEk',
  authDomain: 'arvind-web-tools-2026.firebaseapp.com',
  projectId: 'arvind-web-tools-2026',
  storageBucket: 'arvind-web-tools-2026.firebasestorage.app',
  messagingSenderId: '402150801135',
  appId: '1:402150801135:web:c6b758c75c37692515e51a',
  measurementId: 'G-1ZYB63VZH5',
};

try {
  const app = initializeApp(firebaseConfig);
  isSupported().then((ok) => {
    if (ok) getAnalytics(app);
  }).catch(() => {});
} catch (_) {
  // Ignore when offline or blocked
}
