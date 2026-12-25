(() => {
  // 휴대폰은 누른 바로 그때 커서를 넣어야 키보드가 열려서, 여는 것까지 여기서 한다
  document.querySelectorAll('.todo-edit').forEach((edit) => {
    edit.querySelector('summary').addEventListener('click', (e) => {
      if (edit.open) return;
      e.preventDefault();
      edit.open = true;
      const input = edit.querySelector('input[name=content]');
      input.focus();
      input.setSelectionRange(input.value.length, input.value.length);
    });
  });
})();
