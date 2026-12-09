# FSRS API — Epic1.2

JWT bắtbuộc, auth.fetch, Cache-Control:no-store. Cổng2929. FSRS4.5/17weights, retention0.9, deterministic (no fuzz), maximum interval36500ngày. Côngthức upstream cố định tại https://github.com/open-spaced-repetition/fsrs4anki/wiki/The-Algorithm/259410b810c39a3bd46f5a2f96e89a4110246813 . Policy học ngắn: Again1phút/Hard5phút/Good10phút cho NEW; Easy tốtnghiệpReview. Learning/Relearning Good/Easy tốtnghiệp ra lịch ngày, Again/Hard lặp bướcngắn. Các mốc là policy, không hardcode mốc tựbịa vào FE.

GET /api/vocabulary/reviews/due?limit=20 (1..100) ->
{asOf:ISO,timezone:'Asia/Ho_Chi_Minh',dueCount:number,newCount:number,reviewedToday:number,reviewCountToday:number,nextDueAt?:ISO,items:ReviewCard[]}
reviewedToday=distinctcardđãônngàyVN; reviewCountToday=sốlượtthật (Again cóthểlặp). dueCount gồmNEW đến hạn; newCount tổngthẻNEW accessible. nextDueAt là mốc gầnnhất trong tươnglai, null/omittednếukhôngcó. items limit từdue_at<=now, sortdueAt/id.

ReviewCard={id,wordId,revision,state:'NEW'|'LEARNING'|'REVIEW'|'RELEARNING',stability,difficulty,elapsedDays,scheduledDays,reps,lapses,dueAt,lastReviewedAt?,word:Word,nextIntervals:Interval[]}
Word DTO giốngvocabulary words: id,term,part?,ipa?,meaning,example?,translation?,imageUrl?,additionalMeanings:[],audio:[{id,kind,locale,gender,url}]. User chỉ thấy publicbookword hoặc notebookword của chính mình/publicnotebook, không đọc private của người khác.
Interval={rating:1|2|3|4,label:'Again'|'Hard'|'Good'|'Easy',intervalSeconds:number,scheduledDays:number,nextState,dueAt:ISO}. FE hiểnthị từintervalSeconds (1phút/5phút/10phút/...ngày), backend lànguồnchuẩn preview. Khôngsuyintervaltừrating. Serverpreview tại thờiđiểm asOf, khi submit servertínhlạinow.

POST /api/vocabulary/reviews/{wordId} body {rating:1|2|3|4,durationMs?:0..3600000,requestId:UUID,expectedRevision:number>=0} ->200
{card:CardSnapshot,nextIntervals:Interval[],pointsAwarded:0}
CardSnapshot giốngReviewCard bỏword vànextIntervals. Same requestId+samepayload retry trả lại snapshot cũ ngay cả khi revisionđãđổi (không thêm log/event); khácpayload409. StaleexpectedRevision409; chưađếnhạn409; khôngcócard/enqueue hoặc khôngcóquyền404. FE409 refreshdue vàyêucầungườihọc xácnhậnlượt mới, khôngtựghilạirating.

Enqueue tựđộng NEW ngay khi signedin chấm word/check (đúnghoặcsai), hoặc PUTknown/flagged cóknown=true hoặcflagged=true. Khôngreset thẻđãcó, kểcảdue đangtươnglai. GETdue cũng phục hồi lazy tốiđa500thẻ/lần từ known/flagged cũ chưa cócard, không tạoevent học giả. Không tựenqueue cả sách dùchưahọc. Private-notebookwords được hỗtrợ khi đãenqueue, khônglộthẻuserkhác.

POST /api/vocabulary/reviews/{wordId}/enqueue bodykhôngbắtbuộc ->200 {wordId,enqueued:boolean}; tườngminh nếu FE cần nút học một từ đã có quyền, khônglàm thayđổilịchcũ. Cũng dùng userJWT, khôngnhậnuserId. Guestgiữônlocalcũ, khônggửiPOSTJWTgiả.

Quantrọng: ratingFSRS làtựđánhgiá, telemetry mode=fsrs/rating nhưng isCorrect=null, khôngtrộn vàoaccuracy đãchấm ởEpic1.1. Giữ nguyên known/flagged API; review đồngbộknown=(rating>=3) trênstateđãcó, giữflagged. Khôngtựcộngđiểm/streak từselfrating; pointsAwarded0, khác với dòng thưởngrating>=3 gợiý trongspec để giữquytắc leaderboardchỉxácnhậnđápánđúng hiệncó. Lượtchấm thậtword/check vẫnthưởngnhưcũ vàenqueueFSRS. FE khônghiệnconfetti“trảlờiđúng”từrating. Streaknếumuốnhểnthịlấytừleaderboardthật, khôngsuytừsốFSRSreviews.

Card revision + requestId bắtbuộc bảo vệ double-click/multi-tab. Snapshot/log/card/knownsync cùngtransaction;analytics dùngsavepointkhônglàmhỏngreview. V13schemaH2/Postgres đồngbộ. Khôngrunapp/applyuserDBtronglượtthựchiện.

Implementation/tests: BE112testsPASS0fail/error/skip với PostgreSQLoptin;6scheduler+5APIscenarios,4concurrentPOSTchỉ1receipt/log/event trênPGthật, retriesJSONBhydrateđúng. FEtypecheck/build193pages/18NodetestsPASS. ChưauserDBmigration/liveUI,startappvẫnđểngườidùng.
