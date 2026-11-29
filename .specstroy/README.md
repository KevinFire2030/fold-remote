# 대화 기록

[history.html](history.html)을 저장한 뒤 브라우저에서 열면 **scrcpy 실행** 채팅을 첫 메시지부터 시간순으로 읽을 수 있습니다. HTML 한 파일에 첨부 이미지와 생성 이미지가 들어 있습니다. 목차에서 대화를 선택하고, 작업 시간을 누르면 중간 진행 메시지를 펼칠 수 있습니다. 마지막의 **전체 대화 원문**에서 텍스트를 복사할 수 있습니다.

## 다음 푸시

이 PC의 Fold Remote 저장소에서 평소처럼 `git push`를 실행합니다. 현재 브랜치를 설정된 원격의 같은 이름 브랜치로 푸시하면, 바뀐 대화는 `.specstroy/history.html` 한 파일의 후속 커밋으로 함께 올라갑니다. 코드 변경 없이 대화만 늘었을 때도 같습니다. 푸시할 때 진행 중이던 답변은 Codex가 그 대화를 마치는 시점에 한 번 더 반영합니다. 이때 로컬 브랜치나 원격 기준 커밋이 달라졌으면 다음 푸시에서 이어집니다.

훅은 이 체크아웃의 Git 디렉터리에 설치됩니다. 일반 푸시가 성공한 뒤 원격 추적 브랜치가 갱신됐을 때 동작합니다. 대화가 추가된 경우에만 기록 커밋을 만듭니다. [Git 훅 문서](https://git-scm.com/docs/githooks)

## 다른 체크아웃에서 연결하기

원본 세션 파일이 있는 PC에서는 저장소 루트에서 Python 3.10 이상과 Git으로 아래 명령을 실행합니다. 세션 경로와 ID는 로컬 Git 설정에 보관합니다.

```text
python -B .specstroy/sync.py install --session "<이 채팅의 rollout JSONL 경로>" --thread "<채팅 ID>" --title "scrcpy 실행"
```

`python -B .specstroy/sync.py export`로 로컬 HTML만 갱신할 수 있습니다. Git 동작과 공개 메시지 선별을 검사하는 명령은 `python -B -m unittest discover -s .specstroy`입니다.
