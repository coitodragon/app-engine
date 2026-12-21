/* Pure-JS SHA-256 (works on http pages, where crypto.subtle is missing) + password lock:
   key = SHA-256 chain (salt, password) ×ITER; keystream = SHA-256(key ‖ counter); check = SHA-256(key ‖ "chk")[0..16]. */
function ppH(m){var K=[],I=[],p=2,n=0;while(n<64){for(var q=2;q*q<=p;q++)if(p%q===0)break;if(q*q>p){if(n<8)I[n]=(Math.pow(p,1/2)%1)*4294967296|0;K[n++]=(Math.pow(p,1/3)%1)*4294967296|0;}p++;}
var l=m.length,N=((l+9+63)>>6)<<6,b=new Uint8Array(N);b.set(m);b[l]=128;var bl=l*8;b[N-1]=bl&255;b[N-2]=bl>>>8&255;b[N-3]=bl>>>16&255;b[N-4]=bl/16777216&255;b[N-5]=bl/4294967296&255;
var h=I.slice(),w=[],o,i,a,c,d,e,f,g,k,z,t,u;
for(o=0;o<N;o+=64){for(i=0;i<16;i++)w[i]=b[o+4*i]<<24|b[o+4*i+1]<<16|b[o+4*i+2]<<8|b[o+4*i+3];
for(i=16;i<64;i++){t=w[i-15];u=w[i-2];w[i]=((t>>>7|t<<25)^(t>>>18|t<<14)^t>>>3)+((u>>>17|u<<15)^(u>>>19|u<<13)^u>>>10)+w[i-7]+w[i-16]|0;}
a=h[0];c=h[1];d=h[2];e=h[3];f=h[4];g=h[5];k=h[6];z=h[7];
for(i=0;i<64;i++){t=z+((f>>>6|f<<26)^(f>>>11|f<<21)^(f>>>25|f<<7))+(f&g^~f&k)+K[i]+w[i]|0;u=((a>>>2|a<<30)^(a>>>13|a<<19)^(a>>>22|a<<10))+(a&c^a&d^c&d)|0;z=k;k=g;g=f;f=e+t|0;e=d;d=c;c=a;a=t+u|0;}
h[0]=h[0]+a|0;h[1]=h[1]+c|0;h[2]=h[2]+d|0;h[3]=h[3]+e|0;h[4]=h[4]+f|0;h[5]=h[5]+g|0;h[6]=h[6]+k|0;h[7]=h[7]+z|0;}
var r=new Uint8Array(32);for(i=0;i<8;i++){r[4*i]=h[i]>>>24;r[4*i+1]=h[i]>>>16&255;r[4*i+2]=h[i]>>>8&255;r[4*i+3]=h[i]&255;}return r;}
function ppCat(a,b){var r=new Uint8Array(a.length+b.length);r.set(a);r.set(b,a.length);return r;}
function ppKey(pw,salt,it){var k=ppH(ppCat(salt,new TextEncoder().encode(pw)));for(var i=0;i<it;i++)k=ppH(ppCat(k,salt));return k;}
function ppChk(k){return ppH(ppCat(k,new TextEncoder().encode('chk'))).slice(0,16);}
function ppXor(k,data){var out=new Uint8Array(data.length),cb=new Uint8Array(4),ks;for(var i=0;i<data.length;i++){if(i%32===0){var n=i/32;cb[0]=n>>>24;cb[1]=n>>>16&255;cb[2]=n>>>8&255;cb[3]=n&255;ks=ppH(ppCat(k,cb));}out[i]=data[i]^ks[i%32];}return out;}
function ppB64(u){var s='';for(var i=0;i<u.length;i+=32768)s+=String.fromCharCode.apply(null,u.subarray(i,i+32768));return btoa(s);}
function ppUnB64(s){s=s.replace(/-/g,'+').replace(/_/g,'/');while(s.length%4)s+='=';var b=atob(s),u=new Uint8Array(b.length);for(var i=0;i<b.length;i++)u[i]=b.charCodeAt(i);return u;}

function ppB64u(u){return ppB64(u).replace(/\+/g,'-').replace(/\//g,'_').replace(/=+$/,'');}
/* Raw DEFLATE decoder (RFC 1951, as zlib wbits=-15 writes it): bookmark code is compressed at build time,
   so the javascript: URL stays far under Firefox's 65536-character bookmark limit. */
function ppInf(src){
var out=[],bi=0,bb=0,bc=0,i,r,s,fin,type,lt,dt,L;
var LB=[3,4,5,6,7,8,9,10,11,13,15,17,19,23,27,31,35,43,51,59,67,83,99,115,131,163,195,227,258],LE=[0,0,0,0,0,0,0,0,1,1,1,1,2,2,2,2,3,3,3,3,4,4,4,4,5,5,5,5,0];
var DB=[1,2,3,4,5,7,9,13,17,25,33,49,65,97,129,193,257,385,513,769,1025,1537,2049,3073,4097,6145,8193,12289,16385,24577],DE=[0,0,0,0,1,1,2,2,3,3,4,4,5,5,6,6,7,7,8,8,9,9,10,10,11,11,12,12,13,13];
function bits(n){while(bc<n){if(bi>=src.length)throw new Error('inflate: end of data');bb|=src[bi++]<<bc;bc+=8;}var v=bb&((1<<n)-1);bb>>>=n;bc-=n;return v;}
function build(len){var c=new Uint16Array(16),o=new Uint16Array(16),y=new Uint16Array(len.length),j;for(j=0;j<len.length;j++)c[len[j]]++;c[0]=0;for(j=1;j<16;j++)o[j]=o[j-1]+c[j-1];for(j=0;j<len.length;j++)if(len[j])y[o[len[j]]++]=j;return {c:c,y:y};}
function dec(t){var code=0,first=0,idx=0,l,n;for(l=1;l<16;l++){code|=bits(1);n=t.c[l];if(code<first+n)return t.y[idx+code-first];idx+=n;first=(first+n)<<1;code<<=1;}throw new Error('inflate: bad code');}
do{fin=bits(1);type=bits(2);
 if(type===0){bb=0;bc=0;r=src[bi]|src[bi+1]<<8;bi+=4;for(i=0;i<r;i++)out.push(src[bi++]);continue;}
 if(type===1){L=[];for(i=0;i<288;i++)L[i]=i<144?8:i<256?9:i<280?7:8;lt=build(L);L=[];for(i=0;i<30;i++)L[i]=5;dt=build(L);}
 else if(type===2){var hl=bits(5)+257,hd=bits(5)+1,hc=bits(4)+4,O=[16,17,18,0,8,7,9,6,10,5,11,4,12,3,13,2,14,1,15],cl=[];for(i=0;i<19;i++)cl[i]=0;
  for(i=0;i<hc;i++)cl[O[i]]=bits(3);var ct=build(cl);L=[];
  while(L.length<hl+hd){s=dec(ct);if(s<16)L.push(s);else if(s===16){var p=L[L.length-1];for(r=3+bits(2);r--;)L.push(p);}else if(s===17){for(r=3+bits(3);r--;)L.push(0);}else{for(r=11+bits(7);r--;)L.push(0);}}
  lt=build(L.slice(0,hl));dt=build(L.slice(hl));}
 else throw new Error('inflate: bad block');
 for(;;){s=dec(lt);if(s<256)out.push(s);else if(s===256)break;else{s-=257;var n=LB[s]+bits(LE[s]),d=dec(dt),st=out.length-(DB[d]+bits(DE[d]));for(i=0;i<n;i++)out.push(out[st+i]);}}
}while(!fin);
return new Uint8Array(out);}
