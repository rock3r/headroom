// The pages work without this script. It shows a password, the hub's work and the time to wait.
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
