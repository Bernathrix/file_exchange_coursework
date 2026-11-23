"use strict";

const picker = document.querySelector("#file-picker");
const dropzone = document.querySelector("#dropzone");
const uploadStatus = document.querySelector("#upload-status");
const copyStatus = document.querySelector("#copy-status");
const maxFileSize = 16 * 1024 * 1024;
let uploading = false;

function showStatus(element, message, failed = false) {
  element.textContent = message;
  element.classList.toggle("problem", failed);
  element.hidden = false;
}

async function upload(file) {
  if (!file || uploading) return;
  if (file.size > maxFileSize) {
    showStatus(uploadStatus, "Файл превышает 16 МиБ.", true);
    return;
  }
  uploading = true;
  picker.disabled = true;
  dropzone.setAttribute("aria-busy", "true");
  showStatus(uploadStatus, "Загружаем «" + file.name + "»…");
  try {
    const response = await fetch("/api/files", {
      method: "POST",
      headers: {
        "Content-Type": "application/octet-stream",
        "X-File-Name": encodeURIComponent(file.name),
        "X-CSRF-Token": document.querySelector('meta[name="csrf-token"]').content,
      },
      body: file,
    });
    if (!response.ok) {
      showStatus(uploadStatus, await response.text(), true);
      return;
    }
    location.assign("/files?notice=uploaded");
  } catch (error) {
    showStatus(uploadStatus, "Загрузка прервалась. Проверьте, что приложение запущено.", true);
  } finally {
    uploading = false;
    picker.disabled = false;
    picker.value = "";
    dropzone.removeAttribute("aria-busy");
  }
}

if (picker && dropzone) {
  picker.addEventListener("change", () => upload(picker.files[0]));
  dropzone.addEventListener("dragover", (event) => {
    if (!event.dataTransfer.types.includes("Files")) return;
    event.preventDefault();
    dropzone.classList.add("dragging");
  });
  dropzone.addEventListener("dragleave", (event) => {
    if (!dropzone.contains(event.relatedTarget)) dropzone.classList.remove("dragging");
  });
  dropzone.addEventListener("drop", (event) => {
    event.preventDefault();
    dropzone.classList.remove("dragging");
    const files = event.dataTransfer.files;
    if (files.length > 1) {
      showStatus(uploadStatus, "Выберите один файл для загрузки.", true);
    } else {
      upload(files[0]);
    }
  });
}

document.addEventListener("submit", (event) => {
  const prompt = event.target.dataset.confirm;
  if (prompt && !window.confirm(prompt)) event.preventDefault();
});

document.addEventListener("click", async (event) => {
  for (const menu of document.querySelectorAll("details.menu[open]")) {
    if (!menu.contains(event.target)) menu.open = false;
  }
  const button = event.target.closest("button[data-copy]");
  if (!button) return;
  const link = new URL(button.dataset.copy, location.origin).href;
  try {
    await navigator.clipboard.writeText(link);
    showStatus(copyStatus, "Ссылка скопирована.");
  } catch (error) {
    showStatus(copyStatus, "Скопируйте ссылку вручную: " + link);
  }
});

document.addEventListener("keydown", (event) => {
  if (event.key !== "Escape") return;
  const menu = event.target.closest("details.menu[open]");
  if (!menu) return;
  menu.open = false;
  menu.querySelector("summary").focus();
});
