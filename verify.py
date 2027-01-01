import json,urllib.request as u,time
for n in range(3):
 body={'model':'local','messages':[{'role':'user','content':['1부터 5까지 숫자만 나열해','한국의 수도는? 한 단어로 답해','로그인 버튼의 ID는 login입니다. click 도구를 호출해.'][n]}],'max_tokens':64,'stream':n==1}
 if n==2:body['tools']=[dict(type='function',function=dict(name='click',description='버튼 클릭',parameters=dict(type='object',properties=dict(id=dict(type='string')),required=['id'])))]
 t=time.time()
 r=u.urlopen(u.Request('http://127.0.0.1:8080/v1/chat/completions',json.dumps(body,ensure_ascii=False).encode(),{'Content-Type':'application/json'}),timeout=60)
 if n==1:
  lines=r.read().decode().splitlines()
  print('SSE', ''.join(json.loads(l[6:])['choices'][0]['delta'].get('content','') for l in lines if l.startswith('data: {')),'data: [DONE]' in lines)
 else:print(json.load(r)['choices'])
 print(round(time.time()-t,2))
