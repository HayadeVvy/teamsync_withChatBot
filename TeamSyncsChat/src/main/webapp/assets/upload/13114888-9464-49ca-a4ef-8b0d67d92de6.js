// ===== 공통 데이터 =====
const TEAMS = [
  {id:1,name:'FE 개발팀',icon:'💻',color:'#f1edff',tc:'#6c5ce7',role:'LEADER',members:6,progress:65,desc:'프론트엔드 개발'},
  {id:2,name:'디자인팀',icon:'🎨',color:'#fff5ea',tc:'#c46121',role:'MEMBER',members:4,progress:40,desc:'UI/UX 디자인'},
  {id:3,name:'백엔드팀',icon:'⚙️',color:'#eef9f4',tc:'#34b77b',role:'MANAGER',members:5,progress:80,desc:'서버 개발'}
];
const MEMBERS = [
  {id:1,name:'홍영준',role:'LEADER',joinDate:'2026-06-10',lastActive:'2026-06-22',avatar:'홍',chatCount:142,cardCount:18,doneCount:11,fileCount:7},
  {id:2,name:'김민준',role:'MEMBER',joinDate:'2026-06-10',lastActive:'2026-06-21',avatar:'김',chatCount:98,cardCount:12,doneCount:8,fileCount:3},
  {id:3,name:'이서연',role:'MANAGER',joinDate:'2026-06-11',lastActive:'2026-06-22',avatar:'이',chatCount:74,cardCount:9,doneCount:6,fileCount:5},
  {id:4,name:'박지훈',role:'MEMBER',joinDate:'2026-06-12',lastActive:'2026-06-20',avatar:'박',chatCount:55,cardCount:7,doneCount:4,fileCount:2},
  {id:5,name:'최유진',role:'MEMBER',joinDate:'2026-06-13',lastActive:'2026-06-19',avatar:'최',chatCount:33,cardCount:4,doneCount:2,fileCount:1},
  {id:6,name:'정다은',role:'MEMBER',joinDate:'2026-06-14',lastActive:'2026-06-18',avatar:'정',chatCount:21,cardCount:3,doneCount:1,fileCount:0},
];
const ME = {id:1,name:'홍영준',avatar:'홍',role:'LEADER'};
const CURRENT_TEAM_ID = 1;

function getTeam(id){return TEAMS.find(t=>t.id===(id||CURRENT_TEAM_ID));}
function roleBadgeHtml(r){
  const m={LEADER:['roleLeader','팀장'],MANAGER:['roleManager','매니저'],MEMBER:['roleMember','팀원']};
  const [cls,txt]=m[r]||m.MEMBER;
  return `<span class="roleBadge ${cls}">${txt}</span>`;
}
function showToast(msg,type=''){
  let t=document.getElementById('globalToast');
  if(!t){t=document.createElement('div');t.id='globalToast';t.style.cssText='position:fixed;bottom:28px;right:28px;background:#171a2b;color:#fff;border-radius:18px;padding:14px 18px;font-size:13px;font-weight:900;box-shadow:0 16px 44px rgba(73,47,133,.12);z-index:9999;display:none';document.body.appendChild(t);}
  t.textContent=msg;t.style.display='block';
  setTimeout(()=>t.style.display='none',2800);
}
