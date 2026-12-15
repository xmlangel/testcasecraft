/**
 * SSE 응답을 이벤트로 나눈다.
 *
 * 네트워크 조각은 줄이나 이벤트 중간에서 잘려 오므로 남은 부분을 들고 있다가 다음 조각에 잇는다.
 *
 * SSE 표준은 `data:` 뒤 공백 하나를 버리라고 하지만 여기서는 버리지 않는다. 서버(Spring
 * SseEmitter)는 구분 공백 없이 `data:값` 으로 보내므로, 그 공백은 LLM 답변의 띄어쓰기다.
 *
 * @param {(event: {event: string, data: string}) => void} onEvent
 * @returns {(text: string) => void} 받은 글자를 넣는 함수
 */
export function createSseParser(onEvent) {
  let buffer = "";
  let event = "message";
  let dataLines = [];

  const handleLine = (line) => {
    if (line === "") {
      if (dataLines.length > 0) {
        onEvent({ event, data: dataLines.join("\n") });
      }
      event = "message";
      dataLines = [];
    } else if (line.startsWith("event:")) {
      event = line.slice(6).trim();
    } else if (line.startsWith("data:")) {
      dataLines.push(line.slice(5));
    }
  };

  return (text) => {
    buffer += text;
    const lines = buffer.split("\n");
    buffer = lines.pop();
    lines.forEach((line) => handleLine(line.replace(/\r$/, "")));
  };
}
