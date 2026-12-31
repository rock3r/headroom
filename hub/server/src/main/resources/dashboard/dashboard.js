// The pages work without this script. It sends a form without losing what is in it, shows a password
// and the time that is left, fills in the code from a link, copies text, and loads a page again when
// the hub has news for it.
"use strict";

const clearProblem = (field) => {
  const help = document.getElementById(`${field.id}-help`);
  field.removeAttribute("aria-invalid");
  help.className = "help";
  help.textContent = help.dataset.hint;
};

const showProblem = (field, ...parts) => {
  const help = document.getElementById(`${field.id}-help`);
  field.setAttribute("aria-invalid", "true");
  help.className = "help problem";
  help.replaceChildren(...parts);
  field.focus();
  field.select();
};

for (const form of document.querySelectorAll("form")) {
  const button = form.querySelector("button[type=submit]");
  const fields = [...form.querySelectorAll(".field input")];
  const password = form.querySelector("input[type=password]:not([data-secret])");
  const text = button.textContent;
  let busy = 0;
  let countdown = 0;

  const setBusy = (isBusy) => {
    clearTimeout(busy);
    button.disabled = isBusy;
    button.classList.remove("busy");
    button.textContent = text;
    // A fast answer shows nothing of this.
    if (isBusy) busy = setTimeout(() => {
      button.classList.add("busy");
      if (button.dataset.busy) button.textContent = button.dataset.busy;
    }, 150);
  };

  // The browser can bring the page back as it was, for example with its Back button.
  addEventListener("pageshow", (event) => { if (event.persisted) setBusy(false); });

  if (fields.length === 0) {
    form.addEventListener("submit", () => setBusy(true));
    continue;
  }

  const show = (shown) => {
    if (!password) return;
    password.type = shown ? "text" : "password";
    reveal.textContent = shown ? "Hide" : "Show";
    reveal.setAttribute("aria-label", `${shown ? "Hide" : "Show"}: ${password.labels[0].textContent}`);
  };
  const reveal = document.createElement("button");
  reveal.type = "button";
  reveal.className = "inside";
  show(false);
  reveal.addEventListener("click", () => show(password.type === "password"));
  password?.parentElement.append(reveal);

  // The button counts down, and the problem goes when the user can try again.
  const waitFor = (span) => {
    const field = span.closest(".field").querySelector("input");
    const end = performance.now() + Number(span.dataset.wait) * 1000;
    span.remove();
    clearInterval(countdown);
    const tick = () => {
      const seconds = Math.ceil((end - performance.now()) / 1000);
      const isOver = seconds <= 0;
      button.disabled = !isOver;
      button.textContent = isOver ? text
        : `Try again in ${seconds > 90 ? `${Math.ceil(seconds / 60)} min` : `${seconds} s`}`;
      if (!isOver) return;
      clearInterval(countdown);
      if (field.hasAttribute("aria-invalid")) clearProblem(field);
    };
    tick();
    countdown = setInterval(tick, 250);
  };

  for (const field of fields) {
    field.addEventListener("input", () => {
      if (!field.hasAttribute("aria-invalid")) return;
      clearProblem(field);
      document.title = document.title.replace(/^Problem: /, "");
    });
    // The page came with this problem. The next key replaces the wrong text.
    if (field.hasAttribute("aria-invalid")) field.select();
  }
  const first = form.querySelector("[data-wait]");
  if (first) waitFor(first);

  // The hub checks the form and answers with a whole page. Only its problem comes into this one.
  form.addEventListener("submit", async (event) => {
    event.preventDefault();
    // Browsers offer to save a password only from a password field.
    show(false);
    setBusy(true);
    let answer;
    let page;
    try {
      answer = await fetch(form.action, { method: "POST", body: new URLSearchParams(new FormData(form)) });
      if (answer.redirected) return location.assign(answer.url);
      page = new DOMParser().parseFromString(await answer.text(), "text/html");
    } catch {
      setBusy(false);
      return showProblem(password ?? fields[0], "The hub does not answer. Check that it is on, then try again.");
    }
    const wrong = page.querySelector("[aria-invalid]");
    const field = wrong && form.querySelector(`#${CSS.escape(wrong.id)}`);
    // Another page than this one, for example because the hub is set up already.
    if (!field) return form.submit();
    setBusy(false);
    for (const old of fields) {
      // A saved secret stays only with the token that it belongs to.
      old.placeholder = page.getElementById(old.id)?.placeholder ?? old.placeholder;
      clearProblem(old);
    }
    showProblem(field, ...page.getElementById(`${field.id}-help`).childNodes);
    document.title = page.title;
    const wait = form.querySelector("[data-wait]");
    if (wait) waitFor(wait);
  });
}

// The link from the hub's log has the code after the `#`, which the browser does not send. It must
// not stay in the address bar or in the history.
const takeCode = () => {
  if (!location.hash) return;
  const code = document.querySelector("#code");
  if (code) {
    code.value = decodeURIComponent(location.hash.slice(1));
    document.querySelector("#code-help").dataset.hint = "Filled in from the link.";
    clearProblem(code);
    document.querySelector("#password").focus();
  }
  history.replaceState(null, "", location.pathname + location.search);
};
takeCode();
// The link can also open in the tab that shows this page already.
addEventListener("hashchange", takeCode);

for (const button of document.querySelectorAll("[data-copy]")) {
  const status = document.createElement("span");
  status.className = "unseen";
  status.setAttribute("role", "status");
  button.after(status);
  button.disabled = false;
  let timer = 0;
  const source = button.parentElement.querySelector("input");
  source?.addEventListener("focus", () => source.select());
  button.addEventListener("click", async () => {
    let isCopied = true;
    try {
      await navigator.clipboard.writeText(button.dataset.copy);
    } catch {
      if (source) source.select();
      else getSelection().selectAllChildren(button.previousElementSibling);
      isCopied = document.execCommand("copy");
    }
    button.textContent = isCopied ? "Copied" : "Selected";
    status.textContent = isCopied ? "Copied" : "The text is selected. Copy it with the keyboard.";
    clearTimeout(timer);
    timer = setTimeout(() => {
      button.textContent = "Copy";
      status.textContent = "";
    }, 2000);
  });
}

for (const left of document.querySelectorAll("[data-left]")) {
  const end = performance.now() + Number(left.dataset.left) * 1000;
  const bar = left.closest(".status")?.querySelector("progress");
  const tick = () => {
    const seconds = Math.max(0, Math.ceil((end - performance.now()) / 1000));
    const minutes = Math.ceil(seconds / 60);
    left.textContent = seconds > 60 ? `${minutes} minutes`
      : seconds === 1 ? "1 second" : `${seconds} seconds`;
    if (!bar) return;
    bar.value = seconds;
    bar.classList.toggle("late", seconds <= 60);
  };
  tick();
  setInterval(tick, 1000);
}

// These words are true once. After the next load they would be old news.
if (location.pathname === "/" && location.search) history.replaceState(null, "", "/");

const watch = document.querySelector("[data-watch]");
if (watch) {
  const text = watch.textContent;
  const pause = text ? 1500 : 5000;
  // The same words as in DevicePages.kt.
  const ago = (seconds) => {
    for (const [unit, size] of [["day", 86_400], ["hour", 3_600], ["minute", 60]]) {
      const count = Math.floor(seconds / size);
      if (count > 0) return count === 1 ? `1 ${unit} ago` : `${count} ${unit}s ago`;
    }
    return "just now";
  };
  const ask = async () => {
    try {
      const answer = await fetch(watch.dataset.watch, { cache: "no-store" });
      const [state, ...ages] = (await answer.text()).split("\n");
      // Without a session the hub answers with its first page, and this page must go too.
      if (state !== watch.dataset.state) return location.reload();
      for (const line of ages) {
        const [id, seconds] = line.split(" ");
        const seen = document.querySelector(`[data-seen="${CSS.escape(id)}"]`);
        if (seen) seen.textContent = ago(Number(seconds));
      }
      if (watch.textContent !== text) watch.textContent = text;
    } catch {
      watch.textContent = watch.dataset.offline ?? "The hub does not answer. Trying again";
    }
    setTimeout(ask, pause);
  };
  setTimeout(ask, pause);
}
