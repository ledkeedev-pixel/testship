const fs=require('fs'), path=require('path');
const root=path.join(__dirname,'../src/main/resources/ships');
const specs=[
 {id:'penteconter',name:'Penteconter',scale:[6.4,5.2,10.8],width:5.5,length:20,deck:4.7,rows:1,oars:25,seats:6,speed:20,accel:8,turn:65,storage:0,draft:.65,wood:'OAK_PLANKS',recipe:['SWS','R R','PPP'],ram:'COPPER_INGOT',stripe:0},
 {id:'bireme',name:'Bireme',scale:[7.2,6.4,11.6],width:6.6,length:21,deck:6.3,rows:2,oars:18,seats:8,speed:19,accel:7,turn:49,storage:9,draft:.9,wood:'SPRUCE_PLANKS',recipe:['SWS','RPR','PPP'],ram:'COPPER_INGOT',stripe:1},
 {id:'quinquereme',name:'Quinquereme',scale:[10,8,13.4],width:8.3,length:22,deck:8,rows:3,oars:16,seats:12,speed:15,accel:5.5,turn:30,storage:27,draft:1.4,wood:'DARK_OAK_PLANKS',recipe:['SWS','RIR','PPP'],ram:'IRON_BLOCK',stripe:2},
 {id:'liburna',name:'Liburna',scale:[5.4,4.9,8],width:5.6,length:18,deck:4.8,rows:2,oars:12,seats:4,speed:25,accel:11,turn:85,storage:9,draft:.53,wood:'BIRCH_PLANKS',recipe:['SWS','R R','PSP'],ram:'IRON_INGOT',stripe:3}
];
const f=(uv)=>Object.fromEntries(['north','south','east','west','up','down'].map(k=>[k,{uv,texture:'#0'}]));
for(const s of specs){
 const a=[],deck=[],details=[],hull=[];
 const box=(from,to,uv,set)=>{const b={from:from.map(x=>+x.toFixed(5)),to:to.map(x=>+x.toFixed(5)),faces:f(uv)};if(set)set.push(a.length);a.push(b);};
 const dark=[8,0,11.8,3.6],plank=[0,4,3.8,7.8],rim=[4,4,7.8,7.8],metal=[8,8,11.8,11.8],cloth=[0,8,3.8,11.8],accent=[[4,0,7.8,3.8],[4,8,7.8,11.8],[8,8,11.8,11.8],[0,0,3.8,3.8]][s.stripe];
 const W=s.width,L=s.length,H=s.deck;
 const bounds=[[-L,-L+3,W*.35],[-L+3,-L+7,W*.72],[-L+7,L-7,W],[L-7,L-3,W*.72],[L-3,L,W*.35]];
 for(const [z0,z1,w] of bounds){
   const raised=(Math.abs((z0+z1)/2)>L-6)? (s.rows===3?1.4:0.65):0;
   box([8-w*.79,0,8+z0],[8+w*.79,H*.45,8+z1],dark,hull);
   box([8-w,H*.35,8+z0],[8+w,H-.48+raised,8+z1],dark,hull);
   box([8-w+.45,H-.48+raised,8+z0],[8+w-.45,H+raised,8+z1],plank,deck);
   for(const sign of [-1,1]){
     let x=8+sign*(w-.28);box([x-.28,H-.48+raised,8+z0],[x+.28,H+.55+raised,8+z1],rim,details);
     box([x-.22,H*.48,8+z0],[x+.22,H*.48+.32,8+z1],accent);
   }
 }
 // Raised curved bow and stern, stepped bronze ram
 box([6.8,H-0.5,8+L-1.1],[9.2,H+2.1,8+L],rim,details);
 box([7,H-.8,8-L],[9,H+2.5,8-L+0.9],rim,details);
 box([6.7,H*.12,8+L],[9.3,H*.12+.85,Math.min(31.6,8+L+2.0)],metal,hull);
 box([7.3,H*.22,Math.min(31.6,8+L+2)],[8.7,H*.22+.55,Math.min(32,8+L+2.6)],metal,hull);
 // Distinct banks of oars; quinquereme represents groups of rowers, not five stacked banks.
 for(let row=0;row<s.rows;row++)for(let i=0;i<s.oars;i++){
   const z=8-L+4.6+(2*L-9.2)*(i+(row%2)*0.38)/(s.oars-0.45);
   // Leave a boarding opening near the aft quarter.
   if(Math.abs(z-(8-L*.35))<1.05)continue;
   const y=H-1.05-row*(H*.22);const outer=W+2.0+row*.45;
   for(const sign of [-1,1]){
      let x0=8+sign*(W-.1),x1=8+sign*outer;
      box([Math.min(x0,x1),y,z-.13],[Math.max(x0,x1),y+.18,z+.13],rim);
      const x2=8+sign*(outer+1.1);
      box([Math.min(x1,x2),y-.48,z-.31],[Math.max(x1,x2),y+.18,z+.31],plank);
   }
 }
 // Mast and sail; lower boom is above passengers.
 const mastZ=s.rows===3?9.4:8.7,top=s.rows===3?27:s.id==='liburna'?22:25;
 box([7.72,H,mastZ-.28],[8.28,top,mastZ+.28],rim);
 const sailW=s.id==='quinquereme'?W+1.5:W+.6;
 box([8-sailW,top-.5,mastZ-.4],[8+sailW,top,mastZ+.4],dark);
 for(let n=0;n<5;n++){
   const y0=top-1-n*1.75,y1=y0-1.75,sw=sailW*(1-n*.07);
   box([8-sw,y1,mastZ-.22+n*.15],[8+sw,y0,mastZ+.10+n*.15],n===2?accent:cloth);
 }
 if(s.id==='quinquereme'){
   // Low fore fighting platform, stern command platform.
   for(const z of [-L+5,L-5]){
     box([4.9,H,8+z-1.7],[11.1,H+1.45,8+z+1.7],dark,details);
     box([4.6,H+1.45,8+z-1.9],[11.4,H+1.95,8+z+1.9],plank,deck);
   }
 } else {
   box([7.7,H,8-L+4],[8.3,H+1.15,8-L+4.5],rim);
 }
 const pts=[[0,H*s.scale[1]/16,(-L+5)*s.scale[2]/16]];
 const pairs=Math.floor((s.seats-1)/2);
 for(let i=0;i<pairs;i++)for(const sign of [-1,1])pts.push([sign*(W*.33)*s.scale[0]/16,H*s.scale[1]/16,(-L+9+(2*L-18)*(i+.2)/Math.max(1,pairs))*s.scale[2]/16]);
 if(pts.length<s.seats)pts.push([0,H*s.scale[1]/16,(L-5)*s.scale[2]/16]);
 const folder=path.join(root,s.id);fs.mkdirSync(folder,{recursive:true});
 fs.writeFileSync(path.join(folder,'model.json'),JSON.stringify({credit:'Original AncientShips galley geometry',textures:{'0':'ancientships:item/palette',particle:'ancientships:item/palette'},elements:a},null,2));
 fs.copyFileSync(path.join(root,'greek_trireme/texture.png'),path.join(folder,'texture.png'));
 const yaml=['name: "'+s.name+'"','scale: '+JSON.stringify(s.scale),'model-yaw-offset: 0','visible-seats: true','speed: '+s.speed,'acceleration: '+s.accel,'turn-rate: '+s.turn,'storage: '+s.storage,'draft: '+s.draft,'half-width: '+(W*s.scale[0]/16).toFixed(3),'bow: '+((L+2.6)*s.scale[2]/16).toFixed(3),'stern: '+(L*s.scale[2]/16).toFixed(3),'deck-elements: '+JSON.stringify(deck),'collision-detail-elements: '+JSON.stringify(details),'hull-elements: '+JSON.stringify(hull),'seats:',...pts.map(p=>'  - '+JSON.stringify(p.map(v=>+v.toFixed(4)))),'recipe:','  shape:',...s.recipe.map(v=>'    - "'+v+'"'),'  ingredients:','    S: STICK','    W: WHITE_WOOL','    R: '+s.ram,'    P: '+s.wood,...(s.id==='quinquereme'?['    I: IRON_INGOT']:[])].join('\n')+'\n';
 fs.writeFileSync(path.join(folder,'ship.yml'),yaml);
 console.log(s.name,a.length,pts.length);
}
