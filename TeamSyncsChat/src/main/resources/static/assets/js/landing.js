// ── NAVBAR SCROLL ACTION ──
window.addEventListener('scroll', () => {
  const navbar = document.getElementById('navbar');
  if (!navbar) return;
  if (window.scrollY > 50) {
    navbar.classList.add('scrolled');
  } else {
    navbar.classList.remove('scrolled');
  }
});

// ── SCREEN SHOWCASE TAB SWITCHER ──
function switchTab(tabId, btn) {
  // 모든 탭 컨텐츠 숨기기
  document.querySelectorAll('.tabContent').forEach(content => {
    content.classList.remove('active');
  });
  // 모든 탭 버튼 비활성화
  document.querySelectorAll('.tabBtn').forEach(button => {
    button.classList.remove('active');
  });

  // 해당 탭 및 버튼 활성화
  const target = document.getElementById(tabId);
  if (target) target.classList.add('active');
  if (btn) btn.classList.add('active');
}

// ── SMOOTH ANCHOR SCROLL (네비 / 푸터 바로가기) ──
document.addEventListener('DOMContentLoaded', () => {
  document.querySelectorAll('a[href^="#"]').forEach(a => {
    a.addEventListener('click', e => {
      const id = a.getAttribute('href');
      if (id.length <= 1) return;
      const el = document.querySelector(id);
      if (!el) return;
      e.preventDefault();
      el.scrollIntoView({ behavior: 'smooth', block: 'start' });
    });
  });
});