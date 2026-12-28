#!/bin/zsh
cd -- "$(dirname -- "$0")" || exit 1
python3 scripts/desktop_sender.py --interactive
read -r 'reply?按回车关闭窗口。'
