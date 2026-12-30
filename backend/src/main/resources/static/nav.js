// the Admin link is only for security officers; the server refuses the page to anyone else
fetch("/api/me/dashboard")
  .then((r) => (r.ok ? r.json() : null))
  .then((me) => {
    if (me && me.role === "SECURITY") {
      document.querySelectorAll('a[href="/admin"]').forEach((a) => { a.style.display = ""; });
    }
  })
  .catch(() => {});
