// The pages work without this script. It shows a password, the hub's work and the time to wait,
// copies the pairing link, and loads a page again when the hub has news for it.
"use strict";

for (const form of document.querySelectorAll("form")) {
  const button = form.querySelector("button[type=submit]");
  const passwords = [...form.querySelectorAll("input[type=password]")];
  const repeat = form.querySelector("#repeat");
  const text = button.textContent;

  if (passwords.length > 0) {
    const reveal = document.createElement("button");
    reveal.type = "button";
    reveal.className = "reveal";
    const show = (shown) => {
      for (const field of passwords) field.type = shown ? "text" : "password";
      reveal.textContent = shown ? "Hide" : "Show";
      reveal.setAttribute("aria-label", shown ? "Hide password" : "Show password");
    };
    show(false);
    reveal.addEventListener("click", () => show(passwords[0].type === "password"));
    passwords[0].parentElement.append(reveal);
    // Browsers offer to save a password only from a password field.
    form.addEventListener("submit", () => show(false));
  }

  if (repeat) {
    const compare = () => {
      const same = repeat.value === passwords[0].value;
      repeat.setCustomValidity(same ? "" : "The two passwords are different.");
    };
    for (const field of passwords) field.addEventListener("input", compare);
  }

  for (const field of form.querySelectorAll("[aria-invalid]")) {
    // The browser puts the focus there. The next key replaces the wrong text.
    field.select();
    field.addEventListener("input", () => field.removeAttribute("aria-invalid"), { once: true });
  }

  let waiting = 0;
  form.addEventListener("submit", () => {
    button.disabled = true;
    waiting = setTimeout(() => {
      button.classList.add("busy");
      if (button.dataset.busy) button.textContent = button.dataset.busy;
    }, 150);
  });

  // The browser can bring the page back as it was, for example with its Back button.
  addEventListener("pageshow", (event) => {
    if (!event.persisted) return;
    clearTimeout(waiting);
    button.disabled = false;
    button.classList.remove("busy");
    button.textContent = text;
  });
}

const wait = document.querySelector("[data-wait]");
if (wait) {
  const button = document.querySelector("button[type=submit]");
  const end = performance.now() + Number(wait.dataset.wait) * 1000;
  const tick = () => {
    const seconds = Math.ceil((end - performance.now()) / 1000);
    button.disabled = seconds > 0;
    button.classList.toggle("blocked", seconds > 0);
    if (seconds <= 0) {
      wait.textContent = "You can try again now.";
      return;
    }
    const minutes = Math.ceil(seconds / 60);
    const left = seconds > 90 ? `${minutes} minutes` : seconds === 1 ? "1 second" : `${seconds} seconds`;
    wait.textContent = `You can try again in ${left}.`;
    setTimeout(tick, 250);
  };
  tick();
}

const link = document.querySelector("#link");
if (link) {
  const copy = document.createElement("button");
  copy.type = "button";
  copy.className = "secondary copy";
  copy.textContent = "Copy link";
  const status = document.createElement("span");
  status.className = "unseen";
  status.setAttribute("role", "status");
  let timer = 0;
  copy.addEventListener("click", async () => {
    let copied = true;
    try {
      await navigator.clipboard.writeText(link.value);
    } catch {
      link.select();
      copied = document.execCommand("copy");
    }
    copy.textContent = copied ? "Copied" : "Press Ctrl or Command and C";
    status.textContent = copied ? "Copied" : "The link is selected. Copy it with the keyboard.";
    clearTimeout(timer);
    timer = setTimeout(() => {
      copy.textContent = "Copy link";
      status.textContent = "";
    }, 2000);
  });
  link.addEventListener("focus", () => link.select());
  link.parentElement.after(copy, status);
}

const left = document.querySelector("[data-left]");
if (left) {
  const end = performance.now() + Number(left.dataset.left) * 1000;
  setInterval(() => {
    const minutes = Math.max(1, Math.ceil((end - performance.now()) / 60_000));
    left.textContent = minutes === 1 ? "1 minute" : `${minutes} minutes`;
  }, 1000);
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
      watch.textContent = "The hub does not answer. Trying again";
    }
    setTimeout(ask, pause);
  };
  setTimeout(ask, pause);
}
